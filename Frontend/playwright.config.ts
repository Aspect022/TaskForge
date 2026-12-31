import { defineConfig } from "@playwright/test";

/** Needs the whole stack: docker compose up -d --build --wait */
export default defineConfig({
  testDir: "e2e",
  use: { baseURL: process.env.WEB_URL ?? "http://localhost:3000", trace: "retain-on-failure" },
});
