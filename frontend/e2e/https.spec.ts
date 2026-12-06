import { test, expect } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { register } from "./account-helpers";
test.use({ trace: "off" });
test("HTTPS HTML has strict policy, HSTS, static contract and request bounds", async ({
  page,
  request,
}) => {
  const response = await page.goto("/");
  expect(response).not.toBeNull();
  expect(response!.headers()["strict-transport-security"]).toContain(
    "max-age=31536000",
  );
  expect(response!.headers()["content-security-policy"]).toContain(
    "default-src 'self'",
  );
  expect(response!.headers()["content-security-policy"]).toContain(
    "frame-ancestors 'none'",
  );
  expect(response!.headers()["referrer-policy"]).toBe("no-referrer");
  const contract = await request.get("/openapi.json");
  expect(contract.headers()["content-type"]).toContain("application/json");
  expect(((await contract.json()) as { openapi: string }).openapi).toMatch(
    /^3\./,
  );
  expect((await request.post("/", { data: "x".repeat(70000) })).status()).toBe(
    413,
  );
  const large = await request.post("/api/v1/auth/register", {
    data: { email: "x".repeat(70000), name: "Large" },
  });
  expect(large.status()).toBe(413);
  expect(large.headers()["content-type"]).toContain("application/problem+json");
  expect(
    ((await large.json()) as { code: string; requestId: string }).code,
  ).toBe("REQUEST_TOO_LARGE");
  expect((await request.get("/actuator/metrics")).status()).toBe(404);
});
test("real HTTPS session rotates, CSRF and origin stay closed, logout invalidates old cookie", async ({
  page,
  request,
  context,
}) => {
  const anonymous = await request.get("/api/v1/auth/csrf");
  expect(anonymous.status()).toBe(200);
  const csrf = ((await anonymous.json()) as { token: string }).token;
  expect(
    (
      await request.post("/api/v1/auth/register", {
        data: { email: `csrf-${randomUUID()}@example.test`, name: "Blocked" },
      })
    ).status(),
  ).toBe(403);
  expect(
    (
      await request.post("/api/v1/auth/register", {
        headers: { "X-CSRF-TOKEN": csrf, Origin: "https://foreign.example" },
        data: { email: `origin-${randomUUID()}@example.test`, name: "Blocked" },
      })
    ).status(),
  ).toBe(403);
  let before = "";
  await register(
    page,
    request,
    `tls-${randomUUID()}@example.test`,
    "TLS Teammate",
    async () => {
      before =
        (await context.cookies()).find((c) => c.name === "__Host-SESSION")
          ?.value ?? "";
    },
  );
  const cookies = await context.cookies();
  const session = cookies.find((c) => c.name === "__Host-SESSION");
  expect(session).toBeDefined();
  expect(before !== "").toBe(true);
  expect(session!.value !== before).toBe(true);
  expect(session!.secure).toBe(true);
  expect(session!.httpOnly).toBe(true);
  expect(session!.sameSite).toBe("Lax");
  expect(session!.path).toBe("/");
  const response = await page.request.get("/api/v1/me");
  expect(response.status()).toBe(200);
  expect(response.headers()["cache-control"]).toContain("no-store");
  await page.getByRole("button", { name: "Sign out", exact: true }).click();
  await expect(
    page.getByRole("heading", { name: "Welcome back." }),
  ).toBeVisible();
  const replay = await request.get("/api/v1/me", {
    headers: { Cookie: `__Host-SESSION=${session!.value}` },
  });
  expect(replay.status()).toBe(401);
  expect(
    (await context.cookies()).find((c) => c.name === "__Host-SESSION")
      ?.value !== session!.value,
  ).toBe(true);
});
