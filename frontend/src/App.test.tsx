import { fireEvent, render, screen } from "@testing-library/react";
import { describe, it, expect, vi } from "vitest";
import { App } from "./App";

describe("foundation workspace", () => {
  it("shows the live Java readiness state", async () => {
    const fetch = vi
      .fn()
      .mockResolvedValue(
        new Response(JSON.stringify({ status: "UP" }), { status: 200 }),
      );
    vi.stubGlobal("fetch", fetch);
    window.history.replaceState({}, "", "/status");
    render(<App />);
    expect(
      await screen.findByRole("heading", {
        name: "A foundation for focused work.",
      }),
    ).toBeVisible();
    expect(await screen.findByText("All systems operational")).toBeVisible();
    expect(fetch).toHaveBeenCalledWith(
      "/actuator/health/readiness",
      expect.objectContaining({ credentials: "same-origin" }),
    );
  });
  it("shows an unavailable service without inventing dashboard data", async () => {
    vi.stubGlobal(
      "fetch",
      vi
        .fn()
        .mockResolvedValue(
          new Response(JSON.stringify({ status: "DOWN" }), { status: 503 }),
        ),
    );
    window.history.replaceState({}, "", "/status");
    render(<App />);
    expect(await screen.findByText("Service unavailable")).toBeVisible();
    expect(screen.getByRole("button", { name: "Check again" })).toBeEnabled();
    expect(screen.queryByText(/24 projects/)).not.toBeInTheDocument();
  });

  it("clears the operational indicator when a successful check is followed by a network failure", async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ status: "UP" }), { status: 200 }),
      )
      .mockRejectedValue(new TypeError("Network unavailable"));
    vi.stubGlobal("fetch", fetch);
    window.history.replaceState({}, "", "/status");
    render(<App />);
    expect(await screen.findByText("All systems operational")).toBeVisible();
    fireEvent.click(screen.getByRole("button", { name: "Check again" }));
    expect(await screen.findByText("Unable to reach service")).toBeVisible();
    expect(
      screen.getByRole("status").querySelector(".status-dot"),
    ).not.toHaveClass("is-ready");
  });
});

describe("account access", () => {
  it("offers a real login form on the login route", async () => {
    window.history.replaceState({}, "", "/login");
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 401 })),
    );
    render(<App />);
    expect(
      await screen.findByRole("heading", { name: "Welcome back." }),
    ).toBeVisible();
    expect(screen.getByLabelText("Email")).toHaveAttribute("type", "email");
    expect(screen.getByLabelText("Password")).toHaveAttribute(
      "autocomplete",
      "current-password",
    );
    expect(screen.getByRole("button", { name: "Sign in" })).toBeEnabled();
  });
  it("asks for proof of email before choosing a password", async () => {
    window.history.replaceState({}, "", "/register");
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 401 })),
    );
    render(<App />);
    expect(
      await screen.findByRole("heading", { name: "Make room for your team." }),
    ).toBeVisible();
    expect(screen.getByLabelText("Your name")).toBeVisible();
    expect(screen.queryByLabelText("Password")).not.toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: "Send verification email" }),
    ).toBeEnabled();
  });
});

it("opens a fresh login form after completing email verification", async () => {
  window.history.replaceState({}, "", "/verify-email#token=test-only-token");
  vi.stubGlobal(
    "fetch",
    vi
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ token: "test-csrf" })),
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 })),
  );
  render(<App />);
  fireEvent.change(screen.getByLabelText("Password"), {
    target: { value: "Correct-Horse-2026" },
  });
  fireEvent.click(screen.getByRole("button", { name: "Verify email" }));
  expect(await screen.findByText("Your password is ready.")).toBeVisible();
  fireEvent.click(screen.getByRole("link", { name: /Continue to sign in/ }));
  expect(await screen.findByLabelText("Email")).toBeVisible();
});

it("provides a limited verification resend form", async () => {
  window.history.replaceState({}, "", "/resend-verification");
  render(<App />);
  expect(
    await screen.findByRole("heading", { name: "Check your inbox." }),
  ).toBeVisible();
  expect(screen.getByLabelText("Email")).toBeVisible();
  expect(
    screen.getByRole("button", { name: "Send verification email" }),
  ).toBeEnabled();
});
