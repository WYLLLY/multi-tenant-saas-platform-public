import { expect, type Page, type APIRequestContext } from "@playwright/test";
export const password = "Portfolio-Test-2026!";
export async function emailLink(
  request: APIRequestContext,
  email: string,
  subject: string,
) {
  let id = "";
  await expect
    .poll(
      async () => {
        const response = await request.get(
          "http://127.0.0.1:8025/api/v1/messages",
        );
        const value = (await response.json()) as {
          messages: {
            ID: string;
            Subject: string;
            To: { Address: string }[];
          }[];
        };
        id =
          value.messages.find(
            (message) =>
              message.Subject === subject &&
              message.To.some((to) => to.Address === email),
          )?.ID ?? "";
        return Boolean(id);
      },
      { timeout: 20000 },
    )
    .toBe(true);
  const response = await request.get(
    `http://127.0.0.1:8025/api/v1/message/${id}`,
  );
  const message = (await response.json()) as { Text: string };
  const link = message.Text.match(/https?:\/\/[^\s]+/u)?.[0];
  if (!link) throw new Error("Delivery contained no action link");
  return link;
}
export async function register(
  page: Page,
  request: APIRequestContext,
  email: string,
  name: string,
  beforeLogin?: () => Promise<void>,
) {
  await page.goto("/register");
  await page.getByLabel("Your name").fill(name);
  await page.getByLabel("Email", { exact: true }).fill(email);
  await page.getByRole("button", { name: "Send verification email" }).click();
  await expect(page.getByRole("status")).toContainText("Check your inbox");
  await page.goto(await emailLink(request, email, "Verify your email"));
  await expect.poll(() => new URL(page.url()).hash).toBe("");
  await page.getByLabel("Password", { exact: true }).fill(password);
  await page.getByRole("button", { name: "Verify email", exact: true }).click();
  await expect(page.getByRole("status")).toContainText(
    "Your password is ready",
  );
  if (beforeLogin) await beforeLogin();
  await page.getByRole("link", { name: "Continue to sign in" }).click();
  await page.getByLabel("Email", { exact: true }).fill(email);
  await page.getByLabel("Password", { exact: true }).fill(password);
  await page.getByRole("button", { name: "Sign in", exact: true }).click();
  await expect(
    page.getByRole("heading", { name: "A place for your team." }),
  ).toBeVisible();
}
