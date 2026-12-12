// `npm run start` runs `node .next/standalone/server.js`, and Next writes the standalone
// bundle without the static assets, so they have to be copied in. This replaced
// `cp -r .next/static .next/standalone/.next/static`, which needs a POSIX shell and fails
// on Windows with "'cp' is not recognized".
import { cpSync, existsSync } from "node:fs";

const from = ".next/static";
const to = ".next/standalone/.next/static";

// Both are checked because cpSync creates every missing parent of `to`. Without this, a build
// that did not produce a standalone bundle would exit 0 and leave `.next/standalone/.next/static`
// behind, and the failure would only show later in `npm run start`, far from its cause. The old
// `cp -r` failed here instead, so the check keeps that property.
if (!existsSync(from)) {
  console.error(`${from} is missing: run \`next build\` first`);
  process.exit(1);
}
if (!existsSync(".next/standalone")) {
  console.error('.next/standalone is missing: run `next build` with output: "standalone" first');
  process.exit(1);
}

cpSync(from, to, { recursive: true });
