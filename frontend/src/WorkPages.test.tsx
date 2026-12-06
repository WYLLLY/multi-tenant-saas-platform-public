import { render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { ErrorMessage } from "./WorkspaceApp";
import { ApiError } from "./api";
import { App } from "./App";
function responses(role: "OWNER" | "MEMBER") {
  vi.stubGlobal(
    "fetch",
    vi.fn(async (input: RequestInfo | URL) => {
      const path = String(input);
      let value: unknown;
      if (path === "/api/v1/me")
        value = {
          id: "user-one",
          email: "user@example.test",
          displayName: "Alex",
        };
      else if (path.endsWith("/dashboard"))
        value = {
          activeProjects: 0,
          todo: 0,
          inProgress: 0,
          done: 0,
          assignedToMe: 0,
          overdue: 0,
        };
      else if (path.includes("/projects"))
        value = { items: [], page: 0, size: 25, hasNext: false };
      else
        value = {
          id: "org-one",
          name: "Studio",
          ownerUserId: "user-one",
          version: 0,
          role,
        };
      return new Response(JSON.stringify(value));
    }),
  );
}
it("offers project creation to an owner on the real project route", async () => {
  window.history.replaceState({}, "", "/organizations/org-one/projects");
  responses("OWNER");
  render(<App />);
  expect(
    await screen.findByRole("heading", { name: "Projects" }),
  ).toBeVisible();
  expect(screen.getByRole("button", { name: "New project" })).toBeEnabled();
});
it("does not offer project creation to a member", async () => {
  window.history.replaceState({}, "", "/organizations/org-one/projects");
  responses("MEMBER");
  render(<App />);
  expect(
    await screen.findByRole("heading", { name: "Projects" }),
  ).toBeVisible();
  expect(
    screen.queryByRole("button", { name: "New project" }),
  ).not.toBeInTheDocument();
});
it("renders zero dashboard statistics from the API", async () => {
  window.history.replaceState({}, "", "/organizations/org-one/dashboard");
  responses("OWNER");
  render(<App />);
  expect(
    await screen.findByRole("heading", { name: "Overview" }),
  ).toBeVisible();
  expect(
    screen.getByRole("region", { name: "Workspace statistics" }),
  ).toHaveTextContent("Active projects");
  expect(screen.queryByText("24 projects")).not.toBeInTheDocument();
});

it("explains a collaborator-only assignment failure", () => {
  render(<ErrorMessage error={new ApiError(400, "INVALID_ASSIGNEE")} />);
  expect(screen.getByRole("alert")).toHaveTextContent(
    "Choose a collaborator from this project.",
  );
});
it("explains invalid login credentials without claiming session expiry", () => {
  render(<ErrorMessage error={new ApiError(401, "INVALID_CREDENTIALS")} />);
  expect(screen.getByRole("alert")).toHaveTextContent(
    "Check your email and password.",
  );
});
