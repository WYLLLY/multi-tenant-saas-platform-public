import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
  act,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { useCurrentUser } from "./WorkspaceApp";
import { App } from "./App";
const alice = {
  id: "actor-a",
  email: "alice@example.test",
  displayName: "Alice",
};
function Probe() {
  const me = useCurrentUser();
  return <p>{me.data?.displayName ?? "Signed out"}</p>;
}
it.each(["identity change", "expiry"])(
  "purges previous actor data and aborts work on %s",
  async (mode) => {
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(JSON.stringify(alice))),
    );
    client.setQueryData(["identity", "me"], alice);
    client.setQueryData(["actor-a", "tenant-a", "tasks"], {
      title: "Private draft",
    });
    render(
      <QueryClientProvider client={client}>
        <Probe />
      </QueryClientProvider>,
    );
    await waitFor(() =>
      expect(client.isFetching({ queryKey: ["identity", "me"] })).toBe(0),
    );
    let pending: AbortSignal | undefined;
    void client
      .fetchQuery({
        queryKey: ["actor-a", "tenant-a", "projects"],
        queryFn: ({ signal }) => {
          pending = signal;
          return new Promise((_resolve, reject) =>
            signal.addEventListener("abort", () =>
              reject(new Error("cancelled")),
            ),
          );
        },
      })
      .catch(() => {});
    await waitFor(() => expect(pending).toBeDefined());
    await act(async () => {
      client.setQueryData(
        ["identity", "me"],
        mode === "expiry"
          ? null
          : { ...alice, id: "actor-b", displayName: "Bob" },
      );
    });
    await waitFor(() =>
      expect(
        client.getQueryData(["actor-a", "tenant-a", "tasks"]),
      ).toBeUndefined(),
    );
    expect(pending?.aborted).toBe(true);
    expect(client.getQueryData(["identity", "me"])).toEqual(
      mode === "expiry" ? null : expect.objectContaining({ id: "actor-b" }),
    );
  },
);
it("paginates organization members through the API", async () => {
  window.history.replaceState({}, "", "/organizations/tenant-a");
  const fetch = vi.fn(async (input: RequestInfo | URL) => {
    const path = String(input);
    let value: unknown;
    if (path === "/api/v1/me") value = alice;
    else if (path.includes("/members"))
      value = {
        items: [
          {
            userId: "member",
            email: "member@example.test",
            displayName: path.includes("page=1")
              ? "Second page teammate"
              : "First page teammate",
            role: "MEMBER",
          },
        ],
        page: path.includes("page=1") ? 1 : 0,
        size: 25,
        hasNext: !path.includes("page=1"),
      };
    else if (path.includes("/invitations"))
      value = { items: [], page: 0, size: 25, hasNext: false };
    else
      value = {
        id: "tenant-a",
        name: "Studio",
        ownerUserId: alice.id,
        version: 0,
        role: "OWNER",
      };
    return new Response(JSON.stringify(value));
  });
  vi.stubGlobal("fetch", fetch);
  render(<App />);
  fireEvent.click(
    await screen.findByRole("button", { name: "People & invitations" }),
  );
  await screen.findByText("First page teammate");
  fireEvent.click(screen.getByRole("button", { name: "Next members" }));
  expect(await screen.findByText("Second page teammate")).toBeVisible();
  expect(
    fetch.mock.calls.some(([path]) =>
      String(path).includes("/members?page=1&size=25"),
    ),
  ).toBe(true);
});
it("resets organization section on a direct tenant route transition", async () => {
  window.history.replaceState({}, "", "/organizations/tenant-a");
  vi.stubGlobal(
    "fetch",
    vi.fn(async (input: RequestInfo | URL) => {
      const path = String(input);
      return new Response(
        JSON.stringify(
          path === "/api/v1/me"
            ? alice
            : path.includes("/members") || path.includes("/invitations")
              ? { items: [], page: 0, size: 25, hasNext: false }
              : {
                  id: path.endsWith("tenant-b") ? "tenant-b" : "tenant-a",
                  name: path.endsWith("tenant-b") ? "Other studio" : "Studio",
                  ownerUserId: alice.id,
                  version: 0,
                  role: "OWNER",
                },
        ),
      );
    }),
  );
  render(<App />);
  fireEvent.click(
    await screen.findByRole("button", { name: "People & invitations" }),
  );
  await act(async () => {
    window.history.pushState({}, "", "/organizations/tenant-b");
    window.dispatchEvent(new PopStateEvent("popstate"));
  });
  await screen.findByRole("heading", { name: "Other studio" });
  expect(screen.getByRole("button", { name: "General" })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  expect(screen.getByLabelText("Workspace name")).toHaveValue("Other studio");
});
it("routes the production entry to actual account access", async () => {
  window.history.replaceState({}, "", "/");
  vi.stubGlobal(
    "fetch",
    vi.fn(async () => new Response(null, { status: 401 })),
  );
  render(<App />);
  expect(
    await screen.findByRole("heading", { name: "Welcome back." }),
  ).toBeVisible();
  expect(screen.queryByText("Upcoming")).not.toBeInTheDocument();
});
it("can reach organizations after the first page", async () => {
  window.history.replaceState({}, "", "/workspace");
  vi.stubGlobal(
    "fetch",
    vi.fn(
      async (input: RequestInfo | URL) =>
        new Response(
          JSON.stringify(
            String(input) === "/api/v1/me"
              ? alice
              : {
                  items: [
                    {
                      id: "org",
                      name: String(input).includes("page=1")
                        ? "Later workspace"
                        : "First workspace",
                      role: "OWNER",
                    },
                  ],
                  page: String(input).includes("page=1") ? 1 : 0,
                  size: 25,
                  hasNext: !String(input).includes("page=1"),
                },
          ),
        ),
    ),
  );
  render(<App />);
  await screen.findByRole("link", { name: /First workspace/ });
  fireEvent.click(screen.getByRole("button", { name: "Next workspaces" }));
  expect(
    await screen.findByRole("link", { name: /Later workspace/ }),
  ).toBeVisible();
});
