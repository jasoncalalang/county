# Plan: pin the api runtime base image by digest

Date: 2026-11-29. Work item: follow-up noted in the deployment PR (county #19) and approved by
Jason on 2026-11-29. Rule: `CLAUDE.md`, dependencies ("Pin exact versions"). `api/Dockerfile`
runs on `registry.access.redhat.com/ubi9/openjdk-21-runtime:1.23`, pinned by tag only because the
registry could not be reached when it was written. The `images` job of `deploy.yml` has since
built and run that image on every pull request and printed its digest. No application code, no
migration, no contract change. Nothing is deployed.

## 1. Scope and non-goals

The digest, read from the `images` job of the `main` run for county #24 (2026-11-28, the
"Print the digest of the api runtime base image" step, and the same value in the build's
`FROM ...:1.23@sha256:...` resolve line):

`sha256:14e5af876865b25abdc15c137dd30e68b3394aaee18e26bd1777036a52a907c5` (a manifest list).

In scope:

- `api/Dockerfile`: `FROM registry.access.redhat.com/ubi9/openjdk-21-runtime:1.23@sha256:14e5...`,
  and the comment above it says how to move the pin instead of why there is none.
- `deploy/tests/test_pipeline.py`: the pin test loses its exception, so every `FROM` image in
  both Dockerfiles must carry a digest. The test of the workflow step follows the new line.
- `.github/workflows/deploy.yml`: the step keeps inspecting the tag without the digest, so a run
  shows what `1.23` resolves to now and a moved tag is visible when someone goes to update the
  pin. It stays informational and does not fail the job.
- `deploy/README.md`: the "not verified" note about the runtime image becomes a short "how to
  update the pin" note.

Non-goals:

- No change of base image, tag or version. No change to `web/Dockerfile`, the chart or the
  `Jenkinsfile` (its Kaniko builds read the same Dockerfile).
- No automatic update tooling.
- This session cannot reach the Red Hat registry, so the image is not pulled here. The `images`
  job on the pull request is the verification: it must build from the pinned line and pass.

## 2. Threat model

Assets: the api container image. Actors: whoever can move a tag in the upstream registry;
a contributor editing the Dockerfile.

| # | Abuse case | Control | Test |
|---|---|---|---|
| P1 | The `1.23` tag is moved to different content and the next build ships it unreviewed | The digest pins the content | P-T1 |
| P2 | A later edit drops the digest or adds an unpinned stage | The pin test has no exception | P-T1 |
| P3 | The digest in the Dockerfile is mistyped or belongs to another image | The `images` job builds from it and runs the hardened smoke test | P-T3 (CI) |
| P4 | The pin goes stale silently | The workflow step prints what the tag resolves to now | P-T2 |

## 3. Test list

| # | Behaviour | Where | Fails first because |
|---|---|---|---|
| P-T1 | Every `FROM` image in `api/Dockerfile` and `web/Dockerfile` that is not an earlier stage carries `@sha256:` and 64 hex digits; the test is renamed to say so | `PinsTest` in `deploy/tests/test_pipeline.py` | the ubi9 line has no digest |
| P-T2 | The workflow's inspect step names the runtime image by its tag without the digest | `test_pipeline.py` | guard after P-T1's fix; say so |
| P-T3 | The `images` job passes on the pull request | CI | n/a |

Run: `python3 -m unittest discover deploy/tests` with Helm on `PATH`.

## 4. Commit sequence

1. `docs: plan pinning the api runtime image by digest` (this file, alone).
2. `test:` P-T1 red (and P-T2 adjusted so it is ready for the pinned line).
3. `fix:` pin the digest in `api/Dockerfile`; nothing to clean up.
4. `docs:` `deploy/README.md` and the playbook follow-up note.

## 5. Open questions

None.
