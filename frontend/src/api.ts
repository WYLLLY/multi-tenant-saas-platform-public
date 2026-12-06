import type { components } from "./api.generated";
export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
  ) {
    super(code);
  }
}
let csrf: string | undefined;
let retrieving: Promise<string> | undefined;
export function clearCsrf() {
  csrf = undefined;
  retrieving = undefined;
}
async function csrfToken(): Promise<string> {
  if (csrf) return csrf;
  retrieving ??= fetch("/api/v1/auth/csrf", {
    credentials: "same-origin",
    cache: "no-store",
    signal: AbortSignal.timeout(10000),
  })
    .then(async (r) => {
      if (!r.ok) throw new ApiError(r.status, "CSRF_UNAVAILABLE");
      const value = (await r.json()) as { token: string };
      if (!value.token) throw new Error("Missing CSRF token");
      csrf = value.token;
      return value.token;
    })
    .finally(() => {
      retrieving = undefined;
    });
  return retrieving;
}
export async function api<T>(
  path: string,
  method = "GET",
  body?: unknown,
  signal?: AbortSignal,
): Promise<T> {
  const headers: Record<string, string> = {};
  if (method !== "GET") headers["X-CSRF-TOKEN"] = await csrfToken();
  if (body !== undefined) headers["Content-Type"] = "application/json";
  const response = await fetch(`/api/v1${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
    credentials: "same-origin",
    cache: "no-store",
    signal: signal
      ? AbortSignal.any([signal, AbortSignal.timeout(10000)])
      : AbortSignal.timeout(10000),
  });
  if (!response.ok) {
    const problem = (await response.json().catch(() => ({}))) as {
      code?: string;
    };
    if (
      response.status === 401 ||
      (response.status === 403 && problem.code === "CSRF_FAILED")
    )
      clearCsrf();
    // The caller displays the error. A failed mutation is never replayed automatically.
    throw new ApiError(response.status, problem.code ?? "REQUEST_FAILED");
  }
  return response.status === 204 || response.status === 202
    ? (undefined as T)
    : ((await response.json()) as T);
}
export async function login(email: string, password: string) {
  const token = await csrfToken();
  const response = await fetch("/api/v1/auth/login", {
    method: "POST",
    credentials: "same-origin",
    cache: "no-store",
    signal: AbortSignal.timeout(10000),
    headers: {
      "Content-Type": "application/x-www-form-urlencoded",
      "X-CSRF-TOKEN": token,
    },
    body: new URLSearchParams({ email, password }),
  });
  if (!response.ok) {
    const problem = (await response.json().catch(() => ({}))) as {
      code?: string;
    };
    if (problem.code === "CSRF_FAILED") clearCsrf();
    throw new ApiError(response.status, problem.code ?? "LOGIN_FAILED");
  }
  clearCsrf();
  await csrfToken();
}
export type User = components["schemas"]["UserView"];
export type Organization = components["schemas"]["OrganizationView"];
export type Role = Organization["role"];
export type Page<T> = Omit<
  components["schemas"]["PageOrganizationView"],
  "items"
> & { items: T[] };
export type Member = components["schemas"]["MemberView"];
export type Invitation = components["schemas"]["InvitationView"];
export type AuditEvent = components["schemas"]["AuditEventView"];

export type Project = components["schemas"]["ProjectView"];
export type WorkTask = components["schemas"]["TaskView"];
export type TaskStatus = WorkTask["status"];
export type TaskPriority = WorkTask["priority"];
export type Collaborator = components["schemas"]["CollaboratorView"];
export type Dashboard = components["schemas"]["DashboardView"];
