import { PageControls } from "./Pagination";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent, type ReactNode } from "react";
import { Link, Navigate, useNavigate, useParams } from "react-router-dom";
import {
  api,
  ApiError,
  type User,
  type Organization,
  type Project,
  type Page,
  type Dashboard,
} from "./api";
import { useCurrentUser, WorkspaceShell, ErrorMessage } from "./WorkspaceApp";

export function useWorkspace(organizationId: string) {
  const me = useCurrentUser();
  const organization = useQuery({
    queryKey: [me.data?.id, organizationId, "organization"],
    queryFn: ({ signal }) =>
      api<Organization>(
        `/organizations/${organizationId}`,
        "GET",
        undefined,
        signal,
      ),
    enabled: !!me.data && !!organizationId,
    retry: false,
  });
  return { me, organization };
}
export function Loading() {
  return (
    <main role="status" className="muted">
      Opening your workspace…
    </main>
  );
}
export function WorkError({ error }: { error: unknown }) {
  if (error instanceof ApiError && error.status === 401)
    return <Navigate to="/login" replace />;
  return (
    <main>
      <h1>Work unavailable.</h1>
      <ErrorMessage error={error} />
      <Link className="text-link" to="/workspace">
        Back to workspaces →
      </Link>
    </main>
  );
}
export function WorkspaceGate({
  scope,
  children,
}: {
  scope: ReturnType<typeof useWorkspace>;
  children: (user: User, organization: Organization) => ReactNode;
}) {
  if (scope.me.isPending) return <Loading />;
  if (scope.me.data === null) return <Navigate to="/login" replace />;
  if (scope.me.isError) return <WorkError error={scope.me.error} />;
  if (scope.organization.isError)
    return <WorkError error={scope.organization.error} />;
  if (!scope.me.data || !scope.organization.data) return <Loading />;
  return children(scope.me.data, scope.organization.data);
}
export { PageControls } from "./Pagination";
export function DashboardPage() {
  const { organizationId = "" } = useParams(),
    scope = useWorkspace(organizationId);
  const stats = useQuery({
    queryKey: [scope.me.data?.id, organizationId, "dashboard"],
    queryFn: ({ signal }) =>
      api<Dashboard>(
        `/organizations/${organizationId}/dashboard`,
        "GET",
        undefined,
        signal,
      ),
    enabled: !!scope.me.data,
    retry: false,
  });
  return (
    <WorkspaceGate scope={scope}>
      {(user, organization) => (
        <WorkspaceShell user={user} organization={organization}>
          <span className="eyebrow">WORKSPACE</span>
          <h1>Overview</h1>
          <p className="intro">{organization.name}</p>
          {stats.isPending ? (
            <p role="status">Loading statistics…</p>
          ) : stats.isError ? (
            <ErrorMessage error={stats.error} />
          ) : stats.data ? (
            <>
              <section aria-label="Workspace statistics">
                <dl className="metrics-grid">
                  {[
                    ["Active projects", stats.data.activeProjects],
                    ["Assigned to you", stats.data.assignedToMe],
                    ["Overdue", stats.data.overdue],
                  ].map(([label, value]) => (
                    <div className="metric-card" key={label}>
                      <dt>{label}</dt>
                      <dd>{value}</dd>
                    </div>
                  ))}
                </dl>
              </section>
              <section className="panel">
                <div className="section-heading">
                  <h2>Task status</h2>
                  <Link
                    className="text-link"
                    to={`/organizations/${organizationId}/projects`}
                  >
                    Open projects →
                  </Link>
                </div>
                <div className="status-counts">
                  <div>
                    <span className="task-dot todo" />
                    To do<strong>{stats.data.todo}</strong>
                  </div>
                  <div>
                    <span className="task-dot in-progress" />
                    In progress<strong>{stats.data.inProgress}</strong>
                  </div>
                  <div>
                    <span className="task-dot done" />
                    Done<strong>{stats.data.done}</strong>
                  </div>
                </div>
                <p className="muted">
                  Active work you can access. Archived work is excluded.
                </p>
              </section>
            </>
          ) : null}
        </WorkspaceShell>
      )}
    </WorkspaceGate>
  );
}
export function ProjectsPage() {
  const { organizationId = "" } = useParams(),
    scope = useWorkspace(organizationId);
  return (
    <WorkspaceGate scope={scope}>
      {(user, organization) => (
        <ProjectsContent
          key={`${user.id}:${organization.id}`}
          user={user}
          organization={organization}
        />
      )}
    </WorkspaceGate>
  );
}
function ProjectsContent({
  user,
  organization,
}: {
  user: User;
  organization: Organization;
}) {
  const client = useQueryClient(),
    navigate = useNavigate();
  const [q, setQ] = useState(""),
    [includeArchived, setIncludeArchived] = useState(false),
    [page, setPage] = useState(0),
    [sort, setSort] = useState("name"),
    [creating, setCreating] = useState(false),
    [busy, setBusy] = useState(false),
    [error, setError] = useState<unknown>(null);
  const params = new URLSearchParams({
    q,
    includeArchived: String(includeArchived),
    page: String(page),
    size: "25",
    sort,
    direction: sort === "name" ? "asc" : "desc",
  });
  const list = useQuery({
    queryKey: [
      user.id,
      organization.id,
      "projects",
      q,
      includeArchived,
      page,
      sort,
    ],
    queryFn: ({ signal }) =>
      api<Page<Project>>(
        `/organizations/${organization.id}/projects?${params}`,
        "GET",
        undefined,
        signal,
      ),
    retry: false,
  });
  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    setBusy(true);
    setError(null);
    try {
      const value = await api<Project>(
        `/organizations/${organization.id}/projects`,
        "POST",
        { name: data.get("name"), description: data.get("description") },
      );
      await client.invalidateQueries({ queryKey: [user.id, organization.id] });
      void navigate(`/organizations/${organization.id}/projects/${value.id}`);
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }
  return (
    <WorkspaceShell user={user} organization={organization}>
      <span className="eyebrow">WORKSPACE</span>
      <div className="page-heading">
        <h1>Projects</h1>
        {organization.role !== "MEMBER" && (
          <button className="primary" onClick={() => setCreating(!creating)}>
            New project
          </button>
        )}
      </div>
      <p className="intro">Projects you can access.</p>
      {creating && (
        <section className="panel">
          <h2>Create a project</h2>
          <form className="stack-form" onSubmit={(e) => void create(e)}>
            <label>
              Project name
              <input name="name" maxLength={200} required autoFocus />
            </label>
            <label>
              Description
              <textarea name="description" maxLength={10000} rows={3} />
            </label>
            <ErrorMessage error={error} />
            <div className="button-row">
              <button type="button" onClick={() => setCreating(false)}>
                Cancel
              </button>
              <button className="primary" disabled={busy}>
                Create project
              </button>
            </div>
          </form>
        </section>
      )}
      <div className="filters">
        <label className="search-field">
          <span className="sr-only">Search projects</span>
          <input
            type="search"
            placeholder="Search projects…"
            value={q}
            maxLength={200}
            onChange={(e) => {
              setQ(e.target.value);
              setPage(0);
            }}
          />
        </label>
        <label>
          <span className="sr-only">Sort projects</span>
          <select
            value={sort}
            onChange={(e) => {
              setSort(e.target.value);
              setPage(0);
            }}
          >
            <option value="name">Name</option>
            <option value="updatedAt">Recently updated</option>
            <option value="createdAt">Recently created</option>
          </select>
        </label>
        <label className="checkbox-label">
          <input
            type="checkbox"
            checked={includeArchived}
            onChange={(e) => {
              setIncludeArchived(e.target.checked);
              setPage(0);
            }}
          />
          Include archived
        </label>
      </div>
      {list.isPending ? (
        <p role="status" className="muted">
          Loading projects…
        </p>
      ) : list.isError ? (
        <ErrorMessage error={list.error} />
      ) : list.data ? (
        <>
          <div className="project-list">
            {list.data.items.length === 0 ? (
              <div className="empty-state">
                {organization.role === "MEMBER"
                  ? "No projects are shared with you yet."
                  : "No projects yet. Create one to begin."}
              </div>
            ) : (
              list.data.items.map((project) => (
                <Link
                  className="project-row"
                  key={project.id}
                  to={`/organizations/${organization.id}/projects/${project.id}`}
                >
                  <span className="project-symbol" aria-hidden="true">
                    ◧
                  </span>
                  <div>
                    <strong>{project.name}</strong>
                    <p>{project.description || "No description"}</p>
                  </div>
                  {project.archived && <span className="badge">Archived</span>}
                  <span className="row-arrow" aria-hidden="true">
                    →
                  </span>
                </Link>
              ))
            )}
          </div>
          <PageControls
            page={page}
            hasNext={list.data.hasNext}
            onPage={setPage}
          />
        </>
      ) : null}
    </WorkspaceShell>
  );
}
