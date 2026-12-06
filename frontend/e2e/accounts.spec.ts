import { expect, test } from "@playwright/test";
import { randomUUID } from "node:crypto";
// Identity traces would contain credentials and single-use links.
test.use({ trace: "off" });
import { register, emailLink } from "./account-helpers";
test("account, organization, real SMTP invitation, membership and reset", async ({
  page,
  context,
  request,
}) => {
  const owner = `owner-${randomUUID()}@example.test`,
    teammate = `member-${randomUUID()}@example.test`,
    workspace = `Design team ${randomUUID().slice(0, 8)}`;
  await register(page, request, owner, "Alex Owner");
  await page.getByLabel("Workspace name").fill(workspace);
  await page.getByRole("button", { name: "Create workspace" }).click();
  await expect(
    page.getByRole("heading", { name: workspace, exact: true }),
  ).toBeVisible();
  const orgUrl = page.url();
  await page.getByRole("button", { name: "People & invitations" }).click();
  await page.getByLabel("Email", { exact: true }).fill(teammate);
  await page.getByRole("button", { name: "Send invitation" }).click();
  await expect(
    page.locator(".data-row").filter({ hasText: teammate }),
  ).toBeVisible();
  const invite = await emailLink(request, teammate, "Join your workspace");
  const memberContext = await context
    .browser()!
    .newContext({ baseURL: new URL(page.url()).origin });
  const member = await memberContext.newPage();
  await register(member, request, teammate, "Robin Member");
  await member.goto(invite);
  await member.getByRole("button", { name: "Accept invitation" }).click();
  await expect(
    member.getByRole("heading", { name: workspace, exact: true }),
  ).toBeVisible();
  await expect(member.getByText("Your role: member")).toBeVisible();
  await expect(
    member.getByRole("button", { name: "People & invitations" }),
  ).toHaveCount(0);
  await page.reload();
  await page.getByRole("button", { name: "People & invitations" }).click();
  await expect(
    page.locator(".data-row").filter({ hasText: "Robin Member" }),
  ).toBeVisible();
  await member.goto("/forgot-password");
  await member.getByLabel("Email", { exact: true }).fill(teammate);
  await member.getByRole("button", { name: "Send reset email" }).click();
  await expect(member.getByRole("status")).toContainText("Check your inbox");
  await member.goto(await emailLink(request, teammate, "Reset your password"));
  await member
    .getByLabel("Password", { exact: true })
    .fill("Updated-Portfolio-2026!");
  await member.getByRole("button", { name: "Update password" }).click();
  await expect(member.getByRole("status")).toContainText(
    "Your password is ready",
  );
  await member.goto(orgUrl);
  await expect(
    member.getByRole("heading", { name: "Welcome back." }),
  ).toBeVisible();
  await member.getByLabel("Email", { exact: true }).fill(teammate);
  await member
    .getByLabel("Password", { exact: true })
    .fill("Updated-Portfolio-2026!");
  await member.getByRole("button", { name: "Sign in", exact: true }).click();
  await expect(
    member.getByRole("heading", { name: "A place for your team." }),
  ).toBeVisible();
  await expect(
    member.getByRole("link", { name: new RegExp(workspace) }),
  ).toBeVisible();
  await memberContext.close();
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
});
