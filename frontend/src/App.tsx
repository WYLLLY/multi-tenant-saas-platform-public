import { DashboardPage, ProjectsPage } from "./WorkPages";
import { ProjectPage } from "./ProjectPage";
import {
  QueryClient,
  QueryClientProvider,
  useQuery,
} from "@tanstack/react-query";
import { useState } from "react";
import {
  BrowserRouter,
  NavLink,
  Routes,
  Route,
  Link,
  Navigate,
} from "react-router-dom";
import {
  AccessPage,
  WorkspacePage,
  OrganizationPage,
  InvitationPage,
} from "./WorkspaceApp";

type Health = { status: "UP" | "DOWN" };
async function readiness(): Promise<Health> {
  const response = await fetch("/actuator/health/readiness", {
    credentials: "same-origin",
    cache: "no-store",
    signal: AbortSignal.timeout(5000),
  });
  if (response.status === 503) return { status: "DOWN" };
  if (!response.ok) throw new Error("Readiness request failed");
  const value: unknown = await response.json();
  if (
    !value ||
    typeof value !== "object" ||
    !("status" in value) ||
    value.status !== "UP"
  ) {
    throw new Error("Invalid readiness response");
  }
  return { status: "UP" };
}

function Foundation() {
  const health = useQuery({
    queryKey: ["foundation", "readiness"],
    queryFn: readiness,
    retry: false,
    staleTime: 15000,
  });
  const ready = !health.isError && health.data?.status === "UP";
  const label = health.isPending
    ? "Checking service…"
    : health.isError
      ? "Unable to reach service"
      : ready
        ? "All systems operational"
        : "Service unavailable";
  return (
    <div className="workspace">
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <aside className="sidebar" aria-label="Workspace navigation">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true">
            w.
          </span>
          <span>
            Workspace<small>SAAS PLATFORM</small>
          </span>
        </div>
        <div className="workspace-switch">
          <span className="workspace-initial" aria-hidden="true">
            W
          </span>
          <div>
            Workspace foundation<small>Development environment</small>
          </div>
        </div>
        <nav aria-label="Main">
          <span className="nav-caption">WORKSPACE</span>
          <NavLink to="/">
            Overview <span aria-hidden="true">↗</span>
          </NavLink>
          <span className="nav-future">
            Projects <small>Upcoming</small>
          </span>
          <NavLink to="/workspace">
            Open workspace <span aria-hidden="true">→</span>
          </NavLink>
        </nav>
        <div className="sidebar-footer">
          <span className="small-dot" /> Workspace preview
          <small>Built for deliberate work.</small>
        </div>
      </aside>
      <div className="main-column">
        <header className="topbar">
          <span>
            Workspace <span aria-hidden="true">/</span>{" "}
            <strong>Overview</strong>
          </span>
          <span className="environment">Development</span>
        </header>
        <main id="main">
          <div className="eyebrow">THE STARTING POINT</div>
          <h1>
            A foundation for <br />
            focused work.
          </h1>
          <p className="intro">
            A shared place for your team’s projects and everyday progress.
            <br className="desktop-break" /> Starting with the things that
            matter: a dependable foundation.
          </p>
          <section className="service-card" aria-labelledby="service-heading">
            <div className="service-top">
              <span className="section-label" id="service-heading">
                SERVICE STATUS
              </span>
              <span className="live-label">LIVE</span>
            </div>
            <div className="service-state" role="status" aria-live="polite">
              <span
                className={`status-dot ${ready ? "is-ready" : ""}`}
                aria-hidden="true"
              />
              {label}
            </div>
            <p>Live availability from the application service.</p>
            <div className="service-bottom">
              <span>Workspace service</span>
              <button
                onClick={() => void health.refetch()}
                disabled={health.isFetching}
              >
                Check again
              </button>
            </div>
          </section>
          <section className="next-section" aria-labelledby="next-heading">
            <div>
              <span className="section-label">WHAT COMES NEXT</span>
              <h2 id="next-heading">Room to grow, intentionally.</h2>
            </div>
            <div className="next-row">
              <span className="step-number">02</span>
              <div>
                <h3>A place for your team</h3>
                <p>Secure access, organizations and invitations.</p>
              </div>
              <span className="upcoming">Upcoming</span>
            </div>
            <div className="next-row">
              <span className="step-number">03</span>
              <div>
                <h3>Work, in one place</h3>
                <p>Projects and tasks, with the right people.</p>
              </div>
              <span className="upcoming">Upcoming</span>
            </div>
          </section>
          <footer className="page-footer">
            A considered workspace. One step at a time.
          </footer>
        </main>
      </div>
    </div>
  );
}

export function App() {
  const [client] = useState(() => new QueryClient());
  return (
    <QueryClientProvider client={client}>
      <BrowserRouter>
        <Routes>
          <Route path="/" element={<Navigate to="/workspace" replace />} />
          <Route path="/status" element={<Foundation />} />
          <Route
            path="/login"
            element={<AccessPage key="login" mode="login" />}
          />
          <Route
            path="/register"
            element={<AccessPage key="register" mode="register" />}
          />
          <Route
            path="/forgot-password"
            element={<AccessPage key="forgot" mode="forgot" />}
          />
          <Route
            path="/resend-verification"
            element={<AccessPage key="resend" mode="resend" />}
          />
          <Route
            path="/verify-email"
            element={<AccessPage key="verify" mode="verify" />}
          />
          <Route
            path="/reset-password"
            element={<AccessPage key="reset" mode="reset" />}
          />
          <Route path="/invite" element={<InvitationPage />} />
          <Route path="/workspace" element={<WorkspacePage />} />
          <Route
            path="/organizations/:organizationId/dashboard"
            element={<DashboardPage />}
          />
          <Route
            path="/organizations/:organizationId/projects"
            element={<ProjectsPage />}
          />
          <Route
            path="/organizations/:organizationId/projects/:projectId"
            element={<ProjectPage />}
          />
          <Route
            path="/organizations/:organizationId"
            element={<OrganizationPage />}
          />
          <Route
            path="*"
            element={
              <main>
                <h1>Page not found.</h1>
                <Link to="/workspace">Back to workspace</Link>
              </main>
            }
          />
        </Routes>
      </BrowserRouter>
    </QueryClientProvider>
  );
}
