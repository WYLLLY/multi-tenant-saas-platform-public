import {
  useInfiniteQuery,
  useQuery,
  useQueryClient,
} from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { Link, useParams } from "react-router-dom";
import {
  api,
  ApiError,
  type User,
  type Organization,
  type Project,
  type WorkTask,
  type Page,
  type Collaborator,
  type Member,
} from "./api";
import { ErrorMessage, WorkspaceShell } from "./WorkspaceApp";
import { useWorkspace, WorkspaceGate, PageControls } from "./WorkPages";
import { TaskDialog } from "./TaskDialog";
export function ProjectPage() {
  const { organizationId = "", projectId = "" } = useParams(),
    scope = useWorkspace(organizationId);
  const project = useQuery({
    queryKey: [scope.me.data?.id, organizationId, "project", projectId],
    queryFn: ({ signal }) =>
      api<Project>(
        `/organizations/${organizationId}/projects/${projectId}`,
        "GET",
        undefined,
        signal,
      ),
    enabled: !!scope.me.data,
    retry: false,
  });
  return (
    <WorkspaceGate scope={scope}>
      {(user, organization) =>
        project.isError ? (
          <WorkspaceShell user={user} organization={organization}>
            <h1>Project unavailable.</h1>
            <ErrorMessage error={project.error} />
            <Link
              className="text-link"
              to={`/organizations/${organizationId}/projects`}
            >
              Back to projects →
            </Link>
          </WorkspaceShell>
        ) : project.data ? (
          <ProjectContent
            key={`${user.id}:${organizationId}:${projectId}`}
            user={user}
            organization={organization}
            project={project.data}
          />
        ) : (
          <p role="status">Loading project…</p>
        )
      }
    </WorkspaceGate>
  );
}
function ProjectSettings({
  project,
  onRefresh,
}: {
  project: Project;
  onRefresh: () => Promise<void>;
}) {
  const [model, setModel] = useState(project),
    [name, setName] = useState(project.name),
    [description, setDescription] = useState(project.description),
    [busy, setBusy] = useState(false),
    [error, setError] = useState<unknown>(null);
  const root = `/organizations/${project.organizationId}/projects/${project.id}`;
  async function save(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const value = await api<Project>(root, "PATCH", {
        name,
        description,
        expectedVersion: model.version,
      });
      setModel(value);
      await onRefresh();
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  }
  async function reload() {
    if (!window.confirm("Reload project settings and discard unsaved edits?"))
      return;
    try {
      const value = await api<Project>(root);
      setModel(value);
      setName(value.name);
      setDescription(value.description);
      setError(null);
      await onRefresh();
    } catch (failure) {
      setError(failure);
    }
  }
  return (
    <section className="panel">
      <h2>Project settings</h2>
      <form className="stack-form" onSubmit={(e) => void save(e)}>
        <label>
          Project name
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            maxLength={200}
            required
          />
        </label>
        <label>
          Project description
          <textarea
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            maxLength={10000}
            rows={3}
          />
        </label>
        <ErrorMessage error={error} />
        <div className="button-row">
          {error instanceof ApiError && error.status === 409 && (
            <button type="button" onClick={() => void reload()}>
              Reload project
            </button>
          )}
          <button disabled={busy}>Save project</button>
        </div>
      </form>
    </section>
  );
}
function ProjectContent({
  user,
  organization,
  project,
}: {
  user: User;
  organization: Organization;
  project: Project;
}) {
  const client = useQueryClient();
  const root = `/organizations/${organization.id}/projects/${project.id}`,
    prefix = [user.id, organization.id],
    manage = organization.role !== "MEMBER";
  const [q, setQ] = useState(""),
    [status, setStatus] = useState(""),
    [includeArchived, setIncludeArchived] = useState(false),
    [page, setPage] = useState(0),
    [settings, setSettings] = useState(false),
    [teamOpen, setTeamOpen] = useState(false),
    [candidate, setCandidate] = useState(""),
    [editing, setEditing] = useState<WorkTask | "new" | null>(null),
    [busy, setBusy] = useState(false),
    [error, setError] = useState<unknown>(null);
  const params = new URLSearchParams({
    q,
    includeArchived: String(includeArchived),
    page: String(page),
    size: "25",
    sort: "createdAt",
    direction: "asc",
  });
  if (status) params.set("status", status);
  const tasks = useQuery({
    queryKey: [
      ...prefix,
      "tasks",
      project.id,
      q,
      status,
      includeArchived,
      page,
    ],
    queryFn: ({ signal }) =>
      api<Page<WorkTask>>(`${root}/tasks?${params}`, "GET", undefined, signal),
    retry: false,
  });
  const people = useInfiniteQuery({
    queryKey: [...prefix, "collaborators", project.id],
    initialPageParam: 0,
    queryFn: ({ pageParam, signal }) =>
      api<Page<Collaborator>>(
        `${root}/collaborators?page=${pageParam}&size=100`,
        "GET",
        undefined,
        signal,
      ),
    getNextPageParam: (last) => (last.hasNext ? last.page + 1 : undefined),
    retry: false,
  });
  const directory = useInfiniteQuery({
    queryKey: [...prefix, "member-options"],
    initialPageParam: 0,
    queryFn: ({ pageParam, signal }) =>
      api<Page<Member>>(
        `/organizations/${organization.id}/members?page=${pageParam}&size=100`,
        "GET",
        undefined,
        signal,
      ),
    getNextPageParam: (last) => (last.hasNext ? last.page + 1 : undefined),
    enabled: manage && teamOpen && !project.archived,
    retry: false,
  });
  const collaborators = Array.from(
    new Map(
      (people.data?.pages.flatMap((p) => p.items) ?? []).map((p) => [
        p.userId,
        p,
      ]),
    ).values(),
  );
  const members = Array.from(
    new Map(
      (directory.data?.pages.flatMap((p) => p.items) ?? []).map((p) => [
        p.userId,
        p,
      ]),
    ).values(),
  );
  async function refresh() {
    await client.invalidateQueries({ queryKey: prefix });
  }
  async function lifecycle() {
    if (
      !window.confirm(
        project.archived
          ? "Restore this project? Individually archived tasks stay archived."
          : "Archive this project? Its tasks will become read-only.",
      )
    )
      return;
    setBusy(true);
    setError(null);
    try {
      await api(`${root}/${project.archived ? "restore" : "archive"}`, "POST", {
        expectedVersion: project.version,
      });
      await refresh();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }
  async function add(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!candidate) return;
    setBusy(true);
    setError(null);
    try {
      await api(`${root}/collaborators/${candidate}`, "PUT");
      setCandidate("");
      await refresh();
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  }
  async function remove(person: Collaborator) {
    if (
      !window.confirm(
        `Remove ${person.displayName} from this project? Their tasks will be unassigned.`,
      )
    )
      return;
    setBusy(true);
    setError(null);
    try {
      await api(`${root}/collaborators/${person.userId}`, "DELETE");
      await refresh();
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  }
  const names = new Map(collaborators.map((p) => [p.userId, p.displayName]));
  return (
    <WorkspaceShell user={user} organization={organization}>
      <Link
        className="breadcrumb"
        to={`/organizations/${organization.id}/projects`}
      >
        ← Projects
      </Link>
      <div className="page-heading">
        <h1>{project.name}</h1>
        {manage && (
          <div className="button-row">
            {!project.archived && (
              <button onClick={() => setSettings(!settings)}>
                Project settings
              </button>
            )}
            <button disabled={busy} onClick={() => void lifecycle()}>
              {project.archived ? "Restore project" : "Archive project"}
            </button>
          </div>
        )}
      </div>
      <p className="intro project-description">
        {project.description || "No project description."}
      </p>
      <ErrorMessage error={error} />
      {project.archived && (
        <p className="notice" role="status">
          This project is archived. Restore it to resume work.
        </p>
      )}
      {settings && manage && !project.archived && (
        <ProjectSettings
          key={project.id}
          project={project}
          onRefresh={refresh}
        />
      )}
      <div className="section-heading tasks-heading">
        <h2>Tasks</h2>
        {!project.archived && (
          <button className="primary" onClick={() => setEditing("new")}>
            New task
          </button>
        )}
      </div>
      <div className="filters">
        <label className="search-field">
          <span className="sr-only">Search tasks</span>
          <input
            type="search"
            placeholder="Search tasks…"
            value={q}
            maxLength={200}
            onChange={(e) => {
              setQ(e.target.value);
              setPage(0);
            }}
          />
        </label>
        <label>
          <span className="sr-only">Filter task status</span>
          <select
            value={status}
            onChange={(e) => {
              setStatus(e.target.value);
              setPage(0);
            }}
          >
            <option value="">All statuses</option>
            <option value="TODO">To do</option>
            <option value="IN_PROGRESS">In progress</option>
            <option value="DONE">Done</option>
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
          Include archived tasks
        </label>
      </div>
      {tasks.isPending ? (
        <p role="status">Loading tasks…</p>
      ) : tasks.isError ? (
        <ErrorMessage error={tasks.error} />
      ) : tasks.data ? (
        <>
          <div className="task-list">
            {tasks.data.items.length === 0 ? (
              <div className="empty-state">No tasks match this view.</div>
            ) : (
              tasks.data.items.map((task) => (
                <button
                  className="task-row"
                  aria-label={`Open task: ${task.title}`}
                  key={task.id}
                  onClick={() => setEditing(task)}
                >
                  <span className={`status-label ${task.status.toLowerCase()}`}>
                    {task.status === "TODO"
                      ? "To do"
                      : task.status === "IN_PROGRESS"
                        ? "In progress"
                        : "Done"}
                  </span>
                  <span className="task-text">
                    <strong>{task.title}</strong>
                    <small>
                      {task.assigneeUserId
                        ? (names.get(task.assigneeUserId) ?? "Assigned")
                        : "Unassigned"}
                      {task.dueDate ? ` · Due ${task.dueDate}` : ""}
                    </small>
                  </span>
                  <span
                    className={`priority-label ${task.priority.toLowerCase()}`}
                  >
                    {task.priority.toLowerCase()}
                  </span>
                  {task.archived && <span className="badge">Archived</span>}
                  <span className="row-arrow" aria-hidden="true">
                    ↗
                  </span>
                </button>
              ))
            )}
          </div>
          <PageControls
            page={page}
            hasNext={tasks.data.hasNext}
            onPage={setPage}
          />
        </>
      ) : null}
      <details
        className="panel collaborators-panel"
        onToggle={(e) => setTeamOpen(e.currentTarget.open)}
      >
        <summary>Collaborators</summary>
        <p className="muted">
          People in this project. Assignments are limited to this list.
        </p>
        <ErrorMessage error={people.error} />
        {!people.isError &&
          collaborators.map((person) => (
            <div className="data-row" key={person.userId}>
              <div>
                {person.displayName}
                <small>{person.email}</small>
              </div>
              {manage && (
                <button
                  className="danger"
                  disabled={busy}
                  onClick={() => void remove(person)}
                >
                  Remove
                </button>
              )}
            </div>
          ))}
        {people.hasNextPage && (
          <button
            disabled={people.isFetchingNextPage}
            onClick={() => void people.fetchNextPage()}
          >
            Load more collaborators
          </button>
        )}
        {manage && !project.archived && (
          <form
            className="inline-form add-collaborator"
            onSubmit={(e) => void add(e)}
          >
            <label>
              Add collaborator
              <select
                required
                value={candidate}
                onChange={(e) => setCandidate(e.target.value)}
              >
                <option value="">Choose a teammate</option>
                {members
                  .filter(
                    (person) =>
                      !collaborators.some((p) => p.userId === person.userId),
                  )
                  .map((person) => (
                    <option key={person.userId} value={person.userId}>
                      {person.displayName} ({person.email})
                    </option>
                  ))}
              </select>
            </label>
            <button disabled={busy || !candidate}>Add to project</button>
            <ErrorMessage error={directory.error} />
            {directory.hasNextPage && (
              <button
                type="button"
                disabled={directory.isFetchingNextPage}
                onClick={() => void directory.fetchNextPage()}
              >
                Load more teammates
              </button>
            )}
          </form>
        )}
      </details>
      {editing !== null && (
        <TaskDialog
          key={editing === "new" ? "new" : editing.id}
          organizationId={organization.id}
          projectId={project.id}
          task={editing === "new" ? undefined : editing}
          projectArchived={project.archived}
          collaborators={collaborators}
          hasMorePeople={!!people.hasNextPage}
          loadingPeople={people.isFetchingNextPage}
          onMorePeople={() => void people.fetchNextPage()}
          onClose={() => setEditing(null)}
          onRefresh={refresh}
        />
      )}
    </WorkspaceShell>
  );
}
