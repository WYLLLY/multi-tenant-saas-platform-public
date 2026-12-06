import { expect, test } from "@playwright/test";

test("workspace reads the real Java/PostgreSQL readiness endpoint", async ({
  page,
  request,
}) => {
  const response = await request.get("/actuator/health/readiness");
  expect(response.status()).toBe(200);
  expect(await response.json()).toEqual({ status: "UP" });
  const ready = page.waitForResponse((r) =>
    r.url().endsWith("/actuator/health/readiness"),
  );
  await page.goto("/status");
  expect((await ready).status()).toBe(200);
  await expect(
    page.getByRole("heading", { name: "A foundation for focused work." }),
  ).toBeVisible();
  await expect(page.getByRole("status")).toHaveText("All systems operational");
  await page.getByRole("button", { name: "Check again" }).click();
  await expect(page.getByRole("status")).toHaveText("All systems operational");
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
});

test("unknown API routes remain closed through the proxy", async ({
  request,
}) => {
  const response = await request.get("/api/v1/projects");
  expect(response.status()).toBe(401);
  expect(response.headers()["content-type"]).toContain(
    "application/problem+json",
  );
  expect((await response.json()).code).toBe("AUTHENTICATION_REQUIRED");
});
