import { expect, test } from "@playwright/test";

test("sign up, run a job and see its live result", async ({ page }) => {
  await page.goto("/console");
  await page.getByRole("button", { name: "Create an account" }).click();
  await page.getByLabel("Email").fill(`web-${Date.now()}@example.com`);
  await page.getByLabel("Password").fill("a-long-password");
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page.getByText("Live updates are on")).toBeVisible();

  await page.getByRole("button", { name: "Submit job" }).click();
  const jobs = page.getByRole("region", { name: "Your jobs" });
  await expect(jobs.locator(".badge")).toHaveText("Completed", { timeout: 20_000 });
  await expect(jobs.getByText("city,orders,revenue")).toBeVisible();

  await page.reload();
  await expect(jobs.locator(".badge")).toHaveText("Completed");

  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.getByRole("heading", { name: "Sign in" })).toBeVisible();
});
