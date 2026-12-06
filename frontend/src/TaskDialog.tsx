import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import {
  api,
  ApiError,
  type WorkTask,
  type Collaborator,
  type TaskStatus,
  type TaskPriority,
} from "./api";
import { ErrorMessage } from "./WorkspaceApp";
type TaskForm = {
  title: string;
  description: string;
  status: TaskStatus;
  priority: TaskPriority;
  dueDate: string;
  assigneeUserId: string;
};
function fields(task?: WorkTask): TaskForm {
  return {
    title: task?.title ?? "",
    description: task?.description ?? "",
    status: task?.status ?? "TODO",
    priority: task?.priority ?? "MEDIUM",
    dueDate: task?.dueDate ?? "",
    assigneeUserId: task?.assigneeUserId ?? "",
  };
}
export function TaskDialog({
  organizationId,
  projectId,
  task,
  projectArchived,
  collaborators,
  hasMorePeople,
  loadingPeople,
  onMorePeople,
  onClose,
  onRefresh,
}: {
  organizationId: string;
  projectId: string;
  task?: WorkTask;
  projectArchived: boolean;
  collaborators: Collaborator[];
  hasMorePeople: boolean;
  loadingPeople: boolean;
  onMorePeople: () => void;
  onClose: () => void;
  onRefresh: () => Promise<void>;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const [model, setModel] = useState(task),
    [form, setForm] = useState(() => fields(task)),
    [busy, setBusy] = useState(false),
    [error, setError] = useState<unknown>(null);
  const root = `/organizations/${organizationId}/projects/${projectId}/tasks`,
    readOnly = projectArchived || !!model?.archived;
  useEffect(() => {
    if (ref.current && !ref.current.open) ref.current.showModal();
  }, []);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (readOnly) return;
    setBusy(true);
    setError(null);
    try {
      const body = {
        ...form,
        dueDate: form.dueDate || null,
        assigneeUserId: form.assigneeUserId || null,
      };
      if (model)
        await api<WorkTask>(`${root}/${model.id}`, "PATCH", {
          ...body,
          expectedVersion: model.version,
        });
      else await api<WorkTask>(root, "POST", body);
      await onRefresh();
      onClose();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }
  async function archive() {
    if (
      !model ||
      !window.confirm(
        model.archived
          ? "Restore this task?"
          : "Archive this task? Unsaved edits will be discarded.",
      )
    )
      return;
    setBusy(true);
    setError(null);
    try {
      await api(
        `${root}/${model.id}/${model.archived ? "restore" : "archive"}`,
        "POST",
        { expectedVersion: model.version },
      );
      await onRefresh();
      onClose();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }
  async function reload() {
    if (
      !model ||
      !window.confirm("Reload this task and discard unsaved edits?")
    )
      return;
    setBusy(true);
    try {
      const latest = await api<WorkTask>(`${root}/${model.id}`);
      setModel(latest);
      setForm(fields(latest));
      setError(null);
      await onRefresh();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }
  return (
    <dialog
      className="task-dialog"
      ref={ref}
      aria-labelledby="task-dialog-title"
      onCancel={(event) => {
        if (busy) event.preventDefault();
        else onClose();
      }}
    >
      <div className="dialog-heading">
        <div>
          <span className="eyebrow">TASK</span>
          <h2 id="task-dialog-title">{model ? "Task details" : "New task"}</h2>
        </div>
        <button
          type="button"
          aria-label="Close task"
          onClick={onClose}
          disabled={busy}
        >
          ×
        </button>
      </div>
      {readOnly && (
        <p className="notice">
          {projectArchived
            ? "This project is archived."
            : "This task is archived. Restore it to edit."}
        </p>
      )}
      <form className="stack-form" onSubmit={(event) => void submit(event)}>
        <label>
          Task title
          <input
            value={form.title}
            onChange={(e) => setForm((v) => ({ ...v, title: e.target.value }))}
            maxLength={200}
            required
            readOnly={readOnly}
            autoFocus
          />
        </label>
        <label>
          Task description
          <textarea
            value={form.description}
            onChange={(e) =>
              setForm((v) => ({ ...v, description: e.target.value }))
            }
            maxLength={10000}
            rows={6}
            readOnly={readOnly}
          />
        </label>
        <div className="form-grid">
          <label>
            Status
            <select
              value={form.status}
              disabled={readOnly}
              onChange={(e) =>
                setForm((v) => ({ ...v, status: e.target.value as TaskStatus }))
              }
            >
              <option value="TODO">To do</option>
              <option value="IN_PROGRESS">In progress</option>
              <option value="DONE">Done</option>
            </select>
          </label>
          <label>
            Priority
            <select
              value={form.priority}
              disabled={readOnly}
              onChange={(e) =>
                setForm((v) => ({
                  ...v,
                  priority: e.target.value as TaskPriority,
                }))
              }
            >
              <option value="LOW">Low</option>
              <option value="MEDIUM">Medium</option>
              <option value="HIGH">High</option>
            </select>
          </label>
        </div>
        <label>
          Due date
          <input
            type="date"
            value={form.dueDate}
            readOnly={readOnly}
            onChange={(e) =>
              setForm((v) => ({ ...v, dueDate: e.target.value }))
            }
          />
        </label>
        <label>
          Assignee
          <select
            value={form.assigneeUserId}
            disabled={readOnly}
            onChange={(e) =>
              setForm((v) => ({ ...v, assigneeUserId: e.target.value }))
            }
          >
            <option value="">Unassigned</option>
            {form.assigneeUserId &&
              !collaborators.some((p) => p.userId === form.assigneeUserId) && (
                <option value={form.assigneeUserId}>Current assignee</option>
              )}
            {collaborators.map((person) => (
              <option key={person.userId} value={person.userId}>
                {person.displayName} ({person.email})
              </option>
            ))}
          </select>
        </label>
        {hasMorePeople && (
          <button type="button" disabled={loadingPeople} onClick={onMorePeople}>
            Load more collaborators
          </button>
        )}
        <p className="muted">
          Only project collaborators can receive an assignment.
        </p>
        <ErrorMessage error={error} />
        {error instanceof ApiError && error.status === 409 && model && (
          <button type="button" disabled={busy} onClick={() => void reload()}>
            Reload task
          </button>
        )}
        {error instanceof ApiError && error.status === 401 && (
          <Link className="text-link" to="/login">
            Sign in again →
          </Link>
        )}
        <div className="dialog-actions">
          {model && !projectArchived && (
            <button
              type="button"
              className={model.archived ? "" : "danger"}
              onClick={() => void archive()}
              disabled={busy}
            >
              {model.archived ? "Restore task" : "Archive task"}
            </button>
          )}
          <span />
          {!readOnly && (
            <button className="primary" disabled={busy}>
              {busy ? "Saving…" : model ? "Save task" : "Create task"}
            </button>
          )}
        </div>
      </form>
    </dialog>
  );
}
