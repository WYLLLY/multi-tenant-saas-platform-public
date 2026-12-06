import { PageControls } from "./Pagination";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  useEffect,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
} from "react";
import {
  Link,
  Navigate,
  NavLink,
  useNavigate,
  useParams,
} from "react-router-dom";
import {
  api,
  login,
  clearCsrf,
  ApiError,
  type User,
  type Organization,
  type Page,
  type Member,
  type Invitation,
  type AuditEvent,
} from "./api";

function message(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code === "INVALID_ASSIGNEE")
      return "Choose a collaborator from this project.";
    if (error.code === "INVALID_CREDENTIALS")
      return "Check your email and password.";
    if (error.status === 401) return "Your session has ended. Sign in again.";
    if (error.code === "CSRF_FAILED")
      return "Your security token changed. Review the form, then submit again.";
    if (error.status === 409)
      return "This changed since you opened it. Refresh before trying again.";
    if (error.status === 429)
      return "Too many attempts. Please try again later.";
    if (error.status === 403) return "Your role does not allow this action.";
    if (error.status === 400) return "Check the form and try again.";
    if (error.status === 404)
      return "This workspace is unavailable to your account.";
  }
  return "We couldn’t confirm the result. Refresh before trying again.";
}
export function ErrorMessage({ error }: { error: unknown }) {
  return error ? (
    <p className="form-error" role="alert">
      {message(error)}
    </p>
  ) : null;
}
export function useCurrentUser() {
  const client = useQueryClient();
  const previous = useRef<string | null | undefined>(undefined);
  const user = useQuery({
    queryKey: ["identity", "me"],
    queryFn: async ({ signal }) => {
      try {
        return await api<User>("/me", "GET", undefined, signal);
      } catch (error) {
        if (error instanceof ApiError && error.status === 401) return null;
        throw error;
      }
    },
    retry: false,
    staleTime: 0,
  });
  useEffect(() => {
    if (!user.isSuccess) return;
    const next = user.data?.id ?? null;
    const old = previous.current;
    previous.current = next;
    if (old !== undefined && old !== next) {
      clearCsrf();
      if (old !== null) {
        const predicate = (query: { queryKey: readonly unknown[] }) =>
          query.queryKey[0] === old;
        void client.cancelQueries({ predicate });
        client.removeQueries({ predicate });
      }
    }
  }, [client, user.data, user.isSuccess]);
  return user;
}
function useLinkToken() {
  const [token] = useState(
    () => new URLSearchParams(window.location.hash.slice(1)).get("token") ?? "",
  );
  useEffect(() => {
    if (window.location.hash)
      window.history.replaceState(
        {},
        "",
        window.location.pathname + window.location.search,
      );
  }, []);
  return token;
}
type Mode = "login" | "register" | "forgot" | "verify" | "reset" | "resend";
const headings: Record<Mode, string> = {
  login: "Welcome back.",
  register: "Make room for your team.",
  forgot: "A fresh start.",
  verify: "Your workspace starts here.",
  reset: "Choose a new password.",
  resend: "Check your inbox.",
};
function AccountForm({
  mode,
  token = "",
  onLogin,
}: {
  mode: Mode;
  token?: string;
  onLogin?: () => void;
}) {
  const client = useQueryClient();
  const navigate = useNavigate();
  const [busy, setBusy] = useState(false),
    [error, setError] = useState<unknown>(null),
    [sent, setSent] = useState(false);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    setBusy(true);
    setError(null);
    try {
      if (mode === "login") {
        await login(String(data.get("email")), String(data.get("password")));
        await client.cancelQueries();
        client.clear();
        if (onLogin) onLogin();
        else void navigate("/workspace");
      } else {
        const path = {
          register: "/auth/register",
          forgot: "/auth/forgot-password",
          resend: "/auth/resend-verification",
          verify: "/auth/verify-email",
          reset: "/auth/reset-password",
        }[mode];
        const body =
          mode === "register"
            ? { email: data.get("email"), displayName: data.get("displayName") }
            : mode === "forgot" || mode === "resend"
              ? { email: data.get("email") }
              : { token, password: data.get("password") };
        await api(path, "POST", body);
        form.reset();
        setSent(true);
      }
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <h1>{headings[mode]}</h1>
      <p className="intro">
        {mode === "register"
          ? "Verify your email, choose a password, then bring your team together."
          : mode === "login"
            ? "Sign in to your shared workspace."
            : mode === "resend"
              ? "We’ll email a verification link if your account is eligible."
              : mode === "forgot"
                ? "We’ll email a reset link if your account is eligible."
                : "Choose a password with 12–128 characters. This link works once."}
      </p>
      {sent ? (
        <div className="notice" role="status">
          {mode === "verify" || mode === "reset" ? (
            <>
              <p>Your password is ready.</p>
              <Link to="/login">Continue to sign in →</Link>
            </>
          ) : (
            <p>
              Check your inbox. If your account is eligible, an email is on its
              way.
            </p>
          )}
        </div>
      ) : (
        <form className="stack-form" onSubmit={(e) => void submit(e)}>
          {mode === "register" && (
            <label>
              Your name
              <input
                name="displayName"
                autoComplete="name"
                maxLength={120}
                required
              />
            </label>
          )}
          {(mode === "login" ||
            mode === "register" ||
            mode === "forgot" ||
            mode === "resend") && (
            <label>
              Email
              <input
                name="email"
                type="email"
                autoComplete="email"
                maxLength={254}
                required
              />
            </label>
          )}
          {(mode === "login" || mode === "verify" || mode === "reset") && (
            <label>
              Password
              <input
                name="password"
                type="password"
                autoComplete={
                  mode === "login" ? "current-password" : "new-password"
                }
                minLength={mode === "login" ? undefined : 12}
                maxLength={128}
                required
              />
            </label>
          )}
          {(mode === "verify" || mode === "reset") && !token && (
            <p role="alert">
              Open the complete link from your email. The link may have expired.
            </p>
          )}
          <ErrorMessage error={error} />
          <button
            className="primary"
            disabled={
              busy || ((mode === "verify" || mode === "reset") && !token)
            }
          >
            {busy
              ? "Working…"
              : {
                  login: "Sign in",
                  register: "Send verification email",
                  resend: "Send verification email",
                  forgot: "Send reset email",
                  verify: "Verify email",
                  reset: "Update password",
                }[mode]}
          </button>
        </form>
      )}
      <div className="access-links">
        {mode === "login" ? (
          <>
            <Link to="/register">Create an account</Link>
            <Link to="/forgot-password">Forgot password?</Link>
            <Link to="/resend-verification">Verify your email</Link>
          </>
        ) : (
          <Link to="/login">Back to sign in</Link>
        )}
      </div>
    </>
  );
}
export function AccessPage({ mode }: { mode: Mode }) {
  const token = useLinkToken();
  return (
    <main className="access-page">
      <Link className="brand" to="/">
        w. <small>WORKSPACE</small>
      </Link>
      <section>
        <AccountForm mode={mode} token={token} />
      </section>
    </main>
  );
}
export function WorkspaceShell({
  user,
  organization,
  children,
}: {
  user: User;
  organization?: Organization;
  children: ReactNode;
}) {
  const client = useQueryClient(),
    navigate = useNavigate();
  const [error, setError] = useState<unknown>(null);
  async function logout(all = false) {
    try {
      await api(all ? "/auth/logout-all" : "/auth/logout", "POST");
      await client.cancelQueries();
      client.clear();
      clearCsrf();
      void navigate("/login");
    } catch (e) {
      setError(e);
    }
  }
  return (
    <div className="workspace">
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <aside className="sidebar">
        <Link to="/workspace" className="brand">
          <span className="brand-mark">w.</span>
          <span>
            Workspace<small>BUILT FOR YOUR TEAM</small>
          </span>
        </Link>
        <nav aria-label="Main">
          <NavLink to="/workspace" end>
            Workspaces
          </NavLink>
          {organization && (
            <>
              <NavLink to={`/organizations/${organization.id}/dashboard`}>
                Overview
              </NavLink>
              <NavLink to={`/organizations/${organization.id}/projects`}>
                Projects
              </NavLink>
            </>
          )}
          {organization && (
            <NavLink to={`/organizations/${organization.id}`} end>
              Organization
            </NavLink>
          )}
        </nav>
        <div className="sidebar-footer">
          <span>{user.displayName}</span>
          <small>{user.email}</small>
          <button onClick={() => void logout()}>Sign out</button>
          <button onClick={() => void logout(true)}>Sign out everywhere</button>
          <ErrorMessage error={error} />
        </div>
      </aside>
      <div className="main-column">
        <header className="topbar">
          <Link to="/workspace">Workspaces</Link>
          <span>{organization?.name ?? "Your account"}</span>
        </header>
        <main id="main">{children}</main>
      </div>
    </div>
  );
}
export function WorkspacePage() {
  const me = useCurrentUser();
  return <WorkspaceContent key={me.data?.id ?? "anonymous"} />;
}
function WorkspaceContent() {
  const me = useCurrentUser(),
    client = useQueryClient(),
    navigate = useNavigate();
  const [page, setPage] = useState(0);
  const [error, setError] = useState<unknown>(null),
    [busy, setBusy] = useState(false);
  const orgs = useQuery({
    queryKey: [me.data?.id, "organizations", page],
    queryFn: ({ signal }) =>
      api<Page<Organization>>(
        `/me/organizations?page=${page}&size=25`,
        "GET",
        undefined,
        signal,
      ),
    enabled: !!me.data,
    retry: false,
  });
  if (me.isPending) return <main role="status">Opening your workspace…</main>;
  if (me.data === null) return <Navigate to="/login" replace />;
  if (me.isError || !me.data)
    return (
      <main>
        <ErrorMessage error={me.error} />
      </main>
    );
  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    setBusy(true);
    setError(null);
    try {
      const org = await api<Organization>("/organizations", "POST", {
        name: data.get("name"),
      });
      await client.invalidateQueries({
        queryKey: [me.data?.id, "organizations"],
      });
      void navigate(`/organizations/${org.id}`);
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }
  return (
    <WorkspaceShell user={me.data}>
      <span className="eyebrow">YOUR WORKSPACES</span>
      <h1>A place for your team.</h1>
      <p className="intro">Choose a workspace or create one to get started.</p>
      <ErrorMessage error={orgs.error} />
      <div className="workspace-list">
        {orgs.data?.items.map((org) => (
          <Link
            className="workspace-row"
            key={org.id}
            to={`/organizations/${org.id}/dashboard`}
          >
            <span>
              {org.name}
              <small>{org.role.toLowerCase()}</small>
            </span>
            <span aria-hidden="true">→</span>
          </Link>
        ))}
        {orgs.data?.items.length === 0 && (
          <p className="muted">
            No workspaces yet. Create your first one below.
          </p>
        )}
      </div>
      {orgs.data && (
        <PageControls
          label="workspaces"
          page={page}
          hasNext={orgs.data.hasNext}
          onPage={setPage}
        />
      )}
      <section className="panel">
        <h2>Create a workspace</h2>
        <form className="inline-form" onSubmit={(e) => void create(e)}>
          <label>
            Workspace name
            <input name="name" maxLength={200} required />
          </label>
          <button className="primary" disabled={busy}>
            Create workspace
          </button>
        </form>
        <ErrorMessage error={error} />
      </section>
    </WorkspaceShell>
  );
}
export function InvitationPage() {
  const token = useLinkToken(),
    me = useCurrentUser(),
    navigate = useNavigate(),
    client = useQueryClient();
  const [error, setError] = useState<unknown>(null),
    [busy, setBusy] = useState(false);
  async function accept() {
    setBusy(true);
    setError(null);
    try {
      const value = await api<{ organizationId: string }>(
        "/invitations/accept",
        "POST",
        { token },
      );
      await client.cancelQueries();
      client.clear();
      void navigate(`/organizations/${value.organizationId}`);
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }
  return (
    <main className="access-page">
      <Link className="brand" to="/">
        w. <small>WORKSPACE</small>
      </Link>
      <section>
        {me.isPending ? (
          <p role="status">Checking your account…</p>
        ) : me.data ? (
          <>
            <h1>Join your team.</h1>
            <p className="intro">
              Accept this invitation as {me.data.email}. Your verified email
              must match the invitation.
            </p>
            <ErrorMessage error={error} />
            <button
              className="primary"
              disabled={busy || !token}
              onClick={() => void accept()}
            >
              Accept invitation
            </button>
            {!token && (
              <p role="alert">Open the full invitation link from your email.</p>
            )}
          </>
        ) : (
          <AccountForm mode="login" onLogin={() => void me.refetch()} />
        )}
      </section>
    </main>
  );
}
export function OrganizationPage() {
  const { organizationId = "" } = useParams();
  const me = useCurrentUser();
  return (
    <OrganizationContent
      key={`${me.data?.id ?? "anonymous"}:${organizationId}`}
    />
  );
}
function OrganizationContent() {
  const { organizationId = "" } = useParams(),
    me = useCurrentUser(),
    client = useQueryClient(),
    navigate = useNavigate();
  const [memberPage, setMemberPage] = useState(0),
    [invitePage, setInvitePage] = useState(0),
    [auditPage, setAuditPage] = useState(0);
  const [tab, setTab] = useState("general"),
    [error, setError] = useState<unknown>(null),
    [busy, setBusy] = useState(false);
  const root = `/organizations/${organizationId}`;
  const key = [me.data?.id, organizationId];
  const org = useQuery({
    queryKey: [...key, "organization"],
    queryFn: ({ signal }) => api<Organization>(root, "GET", undefined, signal),
    enabled: !!me.data,
    retry: false,
  });
  const admin = !!org.data && org.data.role !== "MEMBER",
    owner = org.data?.role === "OWNER";
  const members = useQuery({
    queryKey: [...key, "members", memberPage],
    queryFn: ({ signal }) =>
      api<Page<Member>>(
        `${root}/members?page=${memberPage}&size=25`,
        "GET",
        undefined,
        signal,
      ),
    enabled: !!me.data && admin && tab === "people",
    retry: false,
  });
  const invites = useQuery({
    queryKey: [...key, "invitations", invitePage],
    queryFn: ({ signal }) =>
      api<Page<Invitation>>(
        `${root}/invitations?page=${invitePage}&size=25`,
        "GET",
        undefined,
        signal,
      ),
    enabled: !!me.data && admin && tab === "people",
    retry: false,
  });
  const audit = useQuery({
    queryKey: [...key, "audit", auditPage],
    queryFn: ({ signal }) =>
      api<Page<AuditEvent>>(
        `${root}/audit-events?page=${auditPage}&size=25`,
        "GET",
        undefined,
        signal,
      ),
    enabled: !!me.data && admin && tab === "audit",
    retry: false,
  });
  if (me.isPending) return <main role="status">Opening your workspace…</main>;
  if (me.data === null) return <Navigate to="/login" replace />;
  if (me.isError || !me.data)
    return (
      <main>
        <ErrorMessage error={me.error} />
      </main>
    );
  async function mutate(path: string, method: string, body?: unknown) {
    setBusy(true);
    setError(null);
    try {
      await api(path, method, body);
      await client.invalidateQueries({ queryKey: key });
      return true;
    } catch (e) {
      setError(e);
      if (e instanceof ApiError && e.status === 401) {
        await client.cancelQueries();
        client.clear();
        clearCsrf();
        void navigate("/login");
      }
      return false;
    } finally {
      setBusy(false);
    }
  }
  async function rename(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    await mutate(root, "PATCH", {
      name: data.get("name"),
      expectedVersion: org.data?.version,
    });
  }
  async function invite(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget,
      data = new FormData(form);
    if (
      await mutate(`${root}/invitations`, "POST", {
        email: data.get("email"),
        role: data.get("role"),
      })
    )
      form.reset();
  }
  if (org.isError)
    return (
      <WorkspaceShell user={me.data}>
        <h1>Workspace unavailable.</h1>
        <ErrorMessage error={org.error} />
      </WorkspaceShell>
    );
  return (
    <WorkspaceShell user={me.data} organization={org.data}>
      <span className="eyebrow">ORGANIZATION</span>
      <h1>{org.data?.name ?? "Your workspace"}</h1>
      <ErrorMessage error={org.error} />
      {org.data && (
        <>
          <p className="intro">Your role: {org.data.role.toLowerCase()}</p>
          <div className="tabs" aria-label="Organization sections">
            {["general", ...(admin ? ["people", "audit"] : [])].map((name) => (
              <button
                key={name}
                aria-pressed={tab === name}
                onClick={() => setTab(name)}
              >
                {name === "people"
                  ? "People & invitations"
                  : name[0]!.toUpperCase() + name.slice(1)}
              </button>
            ))}
          </div>
          <ErrorMessage error={error} />
          {tab === "general" && (
            <section className="panel">
              <h2>Workspace settings</h2>
              {admin ? (
                <form className="inline-form" onSubmit={(e) => void rename(e)}>
                  <label>
                    Workspace name
                    <input
                      name="name"
                      defaultValue={org.data.name}
                      key={org.data.name}
                      maxLength={200}
                      required
                    />
                  </label>
                  <button disabled={busy}>Save name</button>
                </form>
              ) : (
                <p className="muted">
                  Your administrators manage this workspace.
                </p>
              )}
              {!owner && (
                <button
                  className="danger"
                  disabled={busy}
                  onClick={() => {
                    if (
                      window.confirm(
                        "Leave this workspace? You will lose access to its projects.",
                      )
                    )
                      void mutate(`${root}/leave`, "POST").then((ok) => {
                        if (ok) void navigate("/workspace");
                      });
                  }}
                >
                  Leave workspace
                </button>
              )}
            </section>
          )}
          {tab === "people" && admin && (
            <>
              <section className="panel">
                <h2>People</h2>
                <ErrorMessage error={members.error} />
                <div className="data-list">
                  {members.data?.items.map((member) => (
                    <div className="data-row" key={member.userId}>
                      <div>
                        {member.displayName}
                        <small>{member.email}</small>
                      </div>
                      <span className="role-label">
                        {member.role.toLowerCase()}
                      </span>
                      {owner && member.role !== "OWNER" && (
                        <>
                          <button
                            disabled={busy}
                            onClick={() =>
                              void mutate(
                                `${root}/members/${member.userId}`,
                                "PATCH",
                                {
                                  role:
                                    member.role === "ADMIN"
                                      ? "MEMBER"
                                      : "ADMIN",
                                },
                              )
                            }
                          >
                            {member.role === "ADMIN"
                              ? "Make member"
                              : "Make admin"}
                          </button>
                          <button
                            disabled={busy}
                            onClick={() => {
                              if (
                                window.confirm(
                                  `Transfer ownership to ${member.displayName}?`,
                                )
                              )
                                void mutate(
                                  `${root}/ownership-transfer`,
                                  "POST",
                                  {
                                    userId: member.userId,
                                    expectedVersion: org.data?.version,
                                  },
                                );
                            }}
                          >
                            Transfer ownership
                          </button>
                        </>
                      )}
                      {member.role !== "OWNER" &&
                        (owner || member.role === "MEMBER") && (
                          <button
                            disabled={busy}
                            className="danger"
                            onClick={() => {
                              if (
                                window.confirm(`Remove ${member.displayName}?`)
                              )
                                void mutate(
                                  `${root}/members/${member.userId}`,
                                  "DELETE",
                                );
                            }}
                          >
                            Remove
                          </button>
                        )}
                    </div>
                  ))}
                </div>
                {members.data && (
                  <PageControls
                    label="members"
                    page={memberPage}
                    hasNext={members.data.hasNext}
                    onPage={setMemberPage}
                  />
                )}
              </section>
              <section className="panel">
                <h2>Invite a teammate</h2>
                <form className="inline-form" onSubmit={(e) => void invite(e)}>
                  <label>
                    Email
                    <input name="email" type="email" maxLength={254} required />
                  </label>
                  <label>
                    Role
                    <select name="role">
                      <option value="MEMBER">Member</option>
                      {owner && <option value="ADMIN">Admin</option>}
                    </select>
                  </label>
                  <button className="primary" disabled={busy}>
                    Send invitation
                  </button>
                </form>
                <ErrorMessage error={invites.error} />
                <div className="data-list">
                  {invites.data?.items.map((invite) => (
                    <div className="data-row" key={invite.id}>
                      <div>
                        {invite.email}
                        <small>
                          {invite.role.toLowerCase()} ·{" "}
                          {invite.state.toLowerCase()} · email{" "}
                          {invite.deliveryState.toLowerCase()}
                        </small>
                      </div>
                      {["PENDING", "EXPIRED"].includes(invite.state) &&
                        (owner || invite.role === "MEMBER") && (
                          <>
                            <button
                              disabled={busy}
                              onClick={() =>
                                void mutate(
                                  `${root}/invitations/${invite.id}/resend`,
                                  "POST",
                                )
                              }
                            >
                              Resend
                            </button>
                            <button
                              disabled={busy}
                              onClick={() =>
                                void mutate(
                                  `${root}/invitations/${invite.id}`,
                                  "DELETE",
                                )
                              }
                            >
                              Revoke
                            </button>
                          </>
                        )}
                    </div>
                  ))}
                </div>
                {invites.data && (
                  <PageControls
                    label="invitations"
                    page={invitePage}
                    hasNext={invites.data.hasNext}
                    onPage={setInvitePage}
                  />
                )}
              </section>
            </>
          )}
          {tab === "audit" && admin && (
            <section className="panel">
              <h2>Activity</h2>
              <ErrorMessage error={audit.error} />
              {audit.data?.items.map((event) => (
                <div className="data-row" key={event.id}>
                  <span>{event.action.toLowerCase().replaceAll("_", " ")}</span>
                  <time dateTime={event.createdAt}>
                    {new Date(event.createdAt).toLocaleString()}
                  </time>
                </div>
              ))}
              {audit.data && (
                <PageControls
                  label="activity"
                  page={auditPage}
                  hasNext={audit.data.hasNext}
                  onPage={setAuditPage}
                />
              )}
            </section>
          )}
        </>
      )}
    </WorkspaceShell>
  );
}
