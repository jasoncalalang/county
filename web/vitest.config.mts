import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["app/**/*.test.{ts,tsx}", "lib/**/*.test.{ts,tsx}", "e2e-real/**/*.test.ts"],
  },
});
