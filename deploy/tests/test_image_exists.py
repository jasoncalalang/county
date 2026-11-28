"""deploy/image-exists.sh against a fake registry: exit 0 when the tag exists, 1 when it is missing, 2 when it cannot tell.

Run from the repository root: python3 -m unittest discover deploy/tests
"""
import os
import subprocess
import threading
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "deploy" / "image-exists.sh"
SECRET_TOKEN = "pull-token-for-the-test"


class FakeRegistry(BaseHTTPRequestHandler):
    """Public repository `team/app` with one tag, `present`. Anonymous pull tokens are free."""

    mode = "ok"
    seen = []

    def log_message(self, *args):
        pass

    def do_GET(self):
        type(self).seen.append((self.path, self.headers.get("Authorization"), self.headers.get("Accept")))
        if self.path.startswith("/token"):
            if self.mode == "denied":
                return self.reply(403, b'{"errors":[{"code":"DENIED","message":"denied"}]}')
            if self.mode == "token-error":
                return self.reply(500, b"oops")
            if self.mode == "no-token-in-answer":
                return self.reply(200, b"{}")
            return self.reply(200, ('{"token":"%s"}' % SECRET_TOKEN).encode())
        if self.mode == "private":
            return self.reply(401, b"unauthorized")
        if self.mode == "broken":
            return self.reply(500, b"oops")
        if self.headers.get("Authorization") != f"Bearer {SECRET_TOKEN}":
            return self.reply(401, b"unauthorized")
        if self.path == "/v2/team/app/manifests/present":
            return self.reply(200, b'{"schemaVersion":2}')
        return self.reply(404, b'{"errors":[{"code":"MANIFEST_UNKNOWN"}]}')

    def reply(self, status, body):
        self.send_response(status)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class ImageExistsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = HTTPServer(("127.0.0.1", 0), FakeRegistry)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()

    def setUp(self):
        FakeRegistry.mode = "ok"
        FakeRegistry.seen = []

    def run_script(self, repository, tag):
        env = {**os.environ, "NO_PROXY": "*", "no_proxy": "*", "IMAGE_EXISTS_SCHEME": "http"}
        host = f"127.0.0.1:{self.server.server_port}"
        return subprocess.run(["sh", str(SCRIPT), host, repository, tag], capture_output=True, text=True, env=env, timeout=60)

    def test_an_existing_tag_exits_0(self):
        result = self.run_script("team/app", "present")
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_a_missing_tag_exits_1(self):
        result = self.run_script("team/app", "absent")
        self.assertEqual(result.returncode, 1, result.stderr)

    def test_a_repository_that_does_not_exist_yet_exits_1(self):
        result = self.run_script("team/never-pushed", "anything")
        self.assertEqual(result.returncode, 1, result.stderr)

    def test_it_asks_for_an_anonymous_pull_token_and_sends_no_credential_of_its_own(self):
        self.run_script("team/app", "present")
        self.assertGreaterEqual(len(FakeRegistry.seen), 2, "no token and manifest requests were made")
        token_request, manifest_request = FakeRegistry.seen[0], FakeRegistry.seen[1]
        self.assertIn("scope=repository:team/app:pull", token_request[0])
        self.assertIsNone(token_request[1])
        self.assertEqual(manifest_request[0], "/v2/team/app/manifests/present")
        self.assertIn("application/vnd.oci.image.index.v1+json", manifest_request[2])

    def test_a_package_the_registry_denies_an_anonymous_token_for_exits_1(self):
        # ghcr.io answers the token request of a package that does not exist yet (or is private) with 403.
        FakeRegistry.mode = "denied"
        result = self.run_script("team/app", "present")
        self.assertEqual(result.returncode, 1, result.stderr)
        self.assertIn("anonymous", result.stderr)

    def test_a_failing_token_endpoint_exits_2(self):
        for mode in ("token-error", "no-token-in-answer"):
            with self.subTest(mode=mode):
                FakeRegistry.mode = mode
                self.assertEqual(self.run_script("team/app", "present").returncode, 2)

    def test_an_unreachable_registry_exits_2(self):
        env = {**os.environ, "NO_PROXY": "*", "no_proxy": "*", "IMAGE_EXISTS_SCHEME": "http"}
        result = subprocess.run(["sh", str(SCRIPT), "127.0.0.1:1", "team/app", "present"],
                                capture_output=True, text=True, env=env, timeout=60)
        self.assertEqual(result.returncode, 2, result.stderr)

    def test_a_private_repository_exits_2_not_1(self):
        FakeRegistry.mode = "private"
        self.assertEqual(self.run_script("team/app", "present").returncode, 2)

    def test_a_registry_error_exits_2_not_1(self):
        FakeRegistry.mode = "broken"
        self.assertEqual(self.run_script("team/app", "present").returncode, 2)

    def test_the_token_is_never_printed(self):
        for tag in ("present", "absent"):
            result = self.run_script("team/app", tag)
            self.assertNotIn(SECRET_TOKEN, result.stdout + result.stderr)

    def test_missing_arguments_exit_2(self):
        result = subprocess.run(["sh", str(SCRIPT)], capture_output=True, text=True, timeout=30)
        self.assertEqual(result.returncode, 2, result.stderr)


if __name__ == "__main__":
    unittest.main()
