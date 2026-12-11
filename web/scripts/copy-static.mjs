// `npm run start` runs `node .next/standalone/server.js`, and Next writes the standalone
// bundle without the static assets, so they have to be copied in. This replaced
// `cp -r .next/static .next/standalone/.next/static`, which needs a POSIX shell and fails
// on Windows with "'cp' is not recognized".
import { cpSync, existsSync } from "node:fs";

const from = ".next/static";
const to = ".next/standalone/.next/static";

if (!existsSync(from)) {
  console.error(`${from} is missing: run \`next build\` first`);
  process.exit(1);
}

cpSync(from, to, { recursive: true });
