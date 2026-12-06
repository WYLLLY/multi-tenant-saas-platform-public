import { beforeEach, expect, it, vi } from "vitest";
import { api, ApiError, clearCsrf } from "./api";
beforeEach(() => clearCsrf());
it("refreshes a rejected CSRF token only for an explicit next submission", async () => {
  const fetch = vi
    .fn()
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: "old" })))
    .mockResolvedValueOnce(
      new Response(JSON.stringify({ code: "CSRF_FAILED" }), { status: 403 }),
    )
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: "new" })))
    .mockResolvedValueOnce(new Response(null, { status: 204 }));
  vi.stubGlobal("fetch", fetch);
  await expect(api("/auth/logout", "POST")).rejects.toBeInstanceOf(ApiError);
  expect(fetch).toHaveBeenCalledTimes(2);
  await api("/auth/logout", "POST");
  expect(fetch).toHaveBeenCalledTimes(4);
  expect(fetch.mock.calls[3]?.[1].headers["X-CSRF-TOKEN"]).toBe("new");
});

it("forgets an obsolete CSRF token after a protected read returns 401", async () => {
  const fetch = vi
    .fn()
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: "old" })))
    .mockResolvedValueOnce(new Response(null, { status: 204 }))
    .mockResolvedValueOnce(
      new Response(JSON.stringify({ code: "AUTHENTICATION_REQUIRED" }), {
        status: 401,
      }),
    )
    .mockResolvedValueOnce(new Response(JSON.stringify({ token: "new" })))
    .mockResolvedValueOnce(new Response(null, { status: 204 }));
  vi.stubGlobal("fetch", fetch);
  await api("/example", "POST", {});
  await expect(api("/me")).rejects.toBeInstanceOf(ApiError);
  await api("/example", "POST", {});
  expect(fetch).toHaveBeenCalledTimes(5);
  expect(fetch.mock.calls[4]?.[1].headers["X-CSRF-TOKEN"]).toBe("new");
});
