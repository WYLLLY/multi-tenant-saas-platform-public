import { expect, test, type Page } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { register, emailLink, password } from "./account-helpers";
// Never retain identity credentials or one-use email links in traces.
test.use({ trace: "off", actionTimeout: 15000 });
async function createProject(page: Page, name: string) {
  await page.getByRole("link", { name: "Projects", exact: true }).click();
  await page.getByRole("button", { name: "New project", exact: true }).click();
  await page.getByLabel("Project name", { exact: true }).fill(name);
  await page
    .getByLabel("Description", { exact: true })
    .fill("Focused delivery for our team.");
  await page
    .getByRole("button", { name: "Create project", exact: true })
    .click();
  await expect(page.getByRole("heading", { name, exact: true })).toBeVisible();
  return page.url();
}
async function noOverflow(page: Page) {
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
}
test("real multi-organization projects, private access, task conflicts and revocation", async ({
  page,
  context,
  request,
}, testInfo) => {
  test.setTimeout(180000);
  const suffix = randomUUID(),
    owner = `work-owner-${suffix}@example.test`,
    teammate = `work-member-${suffix}@example.test`;
  const workspace = `Studio ${suffix.slice(0, 8)}`;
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
  const privateUrl = await createProject(page, "Private planning");
  const projectUrl = await createProject(page, "Product launch");
  await page.getByText("Collaborators", { exact: true }).click();
  const memberContext = await context.browser()!.newContext({
    baseURL: new URL(page.url()).origin,
    ignoreHTTPSErrors: process.env.E2E_HTTPS === "1",
    viewport: page.viewportSize() ?? undefined,
  });
  const member = await memberContext.newPage();
  await register(member, request, teammate, "Robin Member");
  await member.goto(invite);
  await member.getByRole("button", { name: "Accept invitation" }).click();
  await expect(
    member.getByRole("heading", { name: workspace, exact: true }),
  ).toBeVisible();
  // Directory is authoritative; refresh after membership acceptance.
  await page.reload();
  await page.getByText("Collaborators", { exact: true }).click();
  await page
    .getByLabel("Add collaborator")
    .selectOption({ label: `Robin Member (${teammate})` });
  await page.getByRole("button", { name: "Add to project" }).click();
  await expect(
    page.locator(".data-row").filter({ hasText: teammate }),
  ).toBeVisible();
  await member.goto(privateUrl);
  await expect(
    member.getByRole("heading", { name: "Project unavailable." }),
  ).toBeVisible();
  await member.goto(projectUrl);
  await expect(
    member.getByRole("heading", { name: "Product launch", exact: true }),
  ).toBeVisible();
  await expect(
    member.getByRole("button", { name: "Project settings", exact: true }),
  ).toHaveCount(0);
  await member.getByRole("button", { name: "New task", exact: true }).click();
  await member
    .getByLabel("Task title", { exact: true })
    .fill("Prepare release notes");
  await member
    .getByRole("textbox", { name: "Task description", exact: true })
    .fill("<script>alert('text only')</script>");
  await member
    .getByRole("combobox", { name: "Priority", exact: true })
    .selectOption("HIGH");
  await member
    .getByRole("combobox", { name: "Assignee", exact: true })
    .selectOption({ label: `Robin Member (${teammate})` });
  await member.getByLabel("Due date", { exact: true }).fill("2000-01-01");
  await member
    .getByRole("button", { name: "Create task", exact: true })
    .click();
  await expect(member.getByRole("dialog")).toHaveCount(0);
  const taskButton = member.getByRole("button", {
    name: /Prepare release notes/,
  });
  await taskButton.focus();
  await member.keyboard.press("Enter");
  await expect(member.getByRole("dialog")).toBeVisible();
  await member.keyboard.press("Escape");
  await expect(member.getByRole("dialog")).toHaveCount(0);

  await member.getByRole("link", { name: "Overview", exact: true }).click();
  await expect(
    member
      .locator(".metric-card")
      .filter({ hasText: "Assigned to you" })
      .locator("dd"),
  ).toHaveText("1");
  await expect(
    member.locator(".metric-card").filter({ hasText: "Overdue" }).locator("dd"),
  ).toHaveText("1");
  await noOverflow(member);
  await member.goto(projectUrl);
  await member.getByRole("button", { name: /Prepare release notes/ }).click();
  await member
    .getByLabel("Task title", { exact: true })
    .fill("Unsaved member draft");
  await page.reload();
  await page.getByRole("button", { name: /Prepare release notes/ }).click();
  await page
    .getByRole("combobox", { name: "Status", exact: true })
    .selectOption("DONE");
  await page.getByRole("button", { name: "Save task", exact: true }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await member.getByRole("button", { name: "Save task", exact: true }).click();
  await expect(member.getByRole("alert")).toContainText("changed");
  await expect(member.getByLabel("Task title", { exact: true })).toHaveValue(
    "Unsaved member draft",
  );
  member.once("dialog", (d) => d.accept());
  await member
    .getByRole("button", { name: "Reload task", exact: true })
    .click();
  await expect(member.getByLabel("Task title", { exact: true })).toHaveValue(
    "Prepare release notes",
  );
  await expect(
    member.getByRole("combobox", { name: "Status", exact: true }),
  ).toHaveValue("DONE");
  await expect(
    member.getByRole("textbox", { name: "Task description", exact: true }),
  ).toHaveValue("<script>alert('text only')</script>");
  await noOverflow(member);
  await member.screenshot({
    path: testInfo.outputPath("task-editor.png"),
    fullPage: true,
  });
  member.once("dialog", (d) => d.accept());
  await member
    .getByRole("button", { name: "Archive task", exact: true })
    .click();
  await expect(member.getByRole("dialog")).toHaveCount(0);
  await expect(
    member.getByRole("button", { name: /Prepare release notes/ }),
  ).toHaveCount(0);
  // Project restore must leave individual task archive intact.
  page.once("dialog", (d) => d.accept());
  await page
    .getByRole("button", { name: "Archive project", exact: true })
    .click();
  await expect(
    page.getByRole("button", { name: "New task", exact: true }),
  ).toHaveCount(0);
  page.once("dialog", (d) => d.accept());
  await page
    .getByRole("button", { name: "Restore project", exact: true })
    .click();
  await expect(
    page.getByRole("button", { name: "New task", exact: true }),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: /Prepare release notes/ }),
  ).toHaveCount(0);
  await page.getByLabel("Include archived tasks").check();
  await page.getByRole("button", { name: /Prepare release notes/ }).click();
  page.once("dialog", (d) => d.accept());
  await page.getByRole("button", { name: "Restore task", exact: true }).click();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  await page.getByText("Collaborators", { exact: true }).click();
  page.once("dialog", (d) => d.accept());
  await page
    .locator(".data-row")
    .filter({ hasText: teammate })
    .getByRole("button", { name: "Remove", exact: true })
    .click();
  await expect(
    page.locator(".data-row").filter({ hasText: teammate }),
  ).toHaveCount(0);
  await page.getByRole("button", { name: /Prepare release notes/ }).click();
  await expect(
    page.getByRole("combobox", { name: "Assignee", exact: true }),
  ).toHaveValue("");
  await page.getByRole("button", { name: "Close task", exact: true }).click();
  await member.reload();
  await expect(
    member.getByRole("heading", { name: "Project unavailable." }),
  ).toBeVisible();
  await member.getByRole("link", { name: "Overview", exact: true }).click();
  await expect(
    member
      .locator(".metric-card")
      .filter({ hasText: "Active projects" })
      .locator("dd"),
  ).toHaveText("0");
  // Same actor switches to a genuinely different tenant; no shared A results.
  await page.goto("/workspace");
  await page.getByLabel("Workspace name").fill("Independent workspace");
  await page.getByRole("button", { name: "Create workspace" }).click();
  await expect(
    page.getByRole("heading", { name: "Independent workspace", exact: true }),
  ).toBeVisible();
  const otherOrgUrl = page.url();
  await page.getByRole("link", { name: "Projects", exact: true }).click();
  await expect(
    page.getByText("No projects yet. Create one to begin."),
  ).toBeVisible();
  await expect(
    page.getByRole("link", { name: /Product launch|Private planning/ }),
  ).toHaveCount(0);
  await member.goto(otherOrgUrl);
  await expect(member.getByRole("alert")).toContainText("unavailable");
  await page.goto(`${orgUrl}/projects`);
  await expect(
    page.getByRole("link", { name: /Product launch/ }),
  ).toBeVisible();
  await noOverflow(page);
  await page.screenshot({
    path: testInfo.outputPath("projects.png"),
    fullPage: true,
  });
  // Delay a genuine tenant-A response; keep the SPA QueryClient alive while switching to B.
  const orgPath = new URL(orgUrl).pathname;
  let release!: () => void,
    observed = false,
    aborted = false;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  const delayed = `**${orgPath}/projects?**`;
  page.on("requestfailed", (r) => {
    if (r.url().includes(`${orgPath}/projects?`)) aborted = true;
  });
  await page.route(delayed, async (route) => {
    const actual = await route.fetch();
    observed = true;
    await gate;
    try {
      await route.fulfill({ response: actual });
    } catch (error) {
      if (!aborted) throw error;
    }
  });
  // Explicit navigation restarts the real stale list query.
  await page
    .getByRole("link", { name: "Workspaces", exact: true })
    .first()
    .click();
  await page.getByRole("link", { name: new RegExp(workspace) }).click();
  await page.getByRole("link", { name: "Projects", exact: true }).click();
  await expect.poll(() => observed).toBe(true);
  await page
    .getByRole("link", { name: "Workspaces", exact: true })
    .first()
    .click();
  await page.getByRole("link", { name: /Independent workspace/ }).click();
  await page.getByRole("link", { name: "Projects", exact: true }).click();
  await expect(
    page.getByText("No projects yet. Create one to begin."),
  ).toBeVisible();
  release();
  await expect.poll(() => aborted).toBe(true);
  await expect(
    page.getByRole("link", { name: /Product launch|Private planning/ }),
  ).toHaveCount(0);
  await page.unroute(delayed);
  // Reuse the same browser as the former owner, now signed in as the revoked Member.
  await page.getByRole("button", { name: "Sign out", exact: true }).click();
  await page.getByLabel("Email", { exact: true }).fill(teammate);
  await page.getByLabel("Password", { exact: true }).fill(password);
  await page.getByRole("button", { name: "Sign in", exact: true }).click();
  await page.getByRole("link", { name: new RegExp(workspace) }).click();
  await page.getByRole("link", { name: "Projects", exact: true }).click();
  await expect(
    page.getByText("No projects are shared with you yet."),
  ).toBeVisible();
  await expect(
    page.getByRole("button", { name: "New project", exact: true }),
  ).toHaveCount(0);
  await memberContext.close();
});
