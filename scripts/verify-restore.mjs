// Destructive integration test ONLY for the fresh disposable GitHub Actions stack.
// Production operator approval is never replaced by this controlled fixture authority.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import { readFile, mkdir } from "node:fs/promises";
assert.equal(
  process.env.GITHUB_ACTIONS,
  "true",
  "This drill is restricted to the disposable CI stack.",
);
assert.equal(process.env.SAAS_DISPOSABLE_DRILL, "1");
const origin = process.env.PUBLIC_ORIGIN;
assert.ok(origin?.startsWith("https://127.0.0.1:"));
function command(file, args, options = {}) {
  try {
    return execFileSync(file, args, {
      encoding: "utf8",
      stdio: ["pipe", "pipe", "pipe"],
      maxBuffer: 8_000_000,
      ...options,
    });
  } catch {
    throw new Error(
      "Disposable recovery operation failed; leave the CI stack quarantined and inspect sanitized reports.",
    );
  }
}
function sql(query) {
  return command(
    "docker",
    [
      "compose",
      "-f",
      "compose.yaml",
      "exec",
      "-T",
      "postgres",
      "psql",
      "-X",
      "-At",
      "-v",
      "ON_ERROR_STOP=1",
      "-U",
      "bootstrap_admin",
      "-d",
      "saas",
    ],
    { input: query },
  ).trim();
}
assert.equal(
  Number(
    sql(
      "select count(*) from identity.users where email not like '%@example.test';",
    ),
  ),
  0,
  "Only controlled example.test fixture accounts may be restored.",
);
const rows = JSON.parse(
  sql(`select coalesce(json_agg(row_to_json(t)),'[]'::json)::text from (
 select u.id::text as actor,u.email,o.id::text as organization,
 (select m.user_id::text from app.memberships m where m.organization_id=o.id and m.user_id<>u.id order by m.user_id limit 1) as target,
 (select o2.id::text from app.organizations o2 where o2.owner_user_id=u.id and o2.id<>o.id order by o2.id limit 1) as retained
 from identity.users u join app.organizations o on o.owner_user_id=u.id where u.display_name='Alex Owner' and u.email_verified order by o.id) t;`),
);
const account = rows.find((r) => r.target && r.retained);
assert.ok(account, "Business E2E must create the owned fixture pair first.");
const cookies = new Map();
let csrf;
function cookieHeader() {
  return [...cookies].map(([k, v]) => `${k}=${v}`).join("; ");
}
async function request(path, method = "GET", data, extra = {}) {
  // Blocking operator subprocesses can outlive pooled keep-alive sockets.
  // Use a fresh TLS connection for each drill request; production clients are unchanged.
  const headers = { Connection: "close", Cookie: cookieHeader(), ...extra };
  if (method !== "GET" && csrf) headers["X-CSRF-TOKEN"] = csrf;
  if (data !== undefined)
    headers["Content-Type"] =
      typeof data === "string"
        ? "application/x-www-form-urlencoded"
        : "application/json";
  const response = await fetch(`${origin}/api/v1${path}`, {
    method,
    headers,
    body:
      data === undefined
        ? undefined
        : typeof data === "string"
          ? data
          : JSON.stringify(data),
    redirect: "error",
    signal: AbortSignal.timeout(20000),
  });
  for (const header of response.headers.getSetCookie()) {
    const first = header.split(";", 1)[0],
      i = first.indexOf("=");
    if (/max-age=0(?:;|$)/i.test(header)) cookies.delete(first.slice(0, i));
    else cookies.set(first.slice(0, i), first.slice(i + 1));
  }
  return response;
}
async function refresh() {
  const r = await request("/auth/csrf");
  assert.equal(r.status, 200);
  csrf = (await r.json()).token;
  assert.equal(typeof csrf, "string");
}
async function login(password, expected) {
  await refresh();
  const r = await request(
    "/auth/login",
    "POST",
    new URLSearchParams({ email: account.email, password }).toString(),
  );
  assert.equal(r.status, expected);
  if (expected === 200) await refresh();
}
await login("Portfolio-Test-2026!", 200);
const oldCookie = cookieHeader();
assert.equal((await request("/me")).status, 200);
await mkdir(".local/ci-recovery", { recursive: true, mode: 0o700 });
const backup = ".local/ci-recovery/backup.dump",
  proof = ".local/ci-recovery/access.json";
const operatorEnv = {
  ...process.env,
  DOCKER_CONTEXT: process.env.DOCKER_CONTEXT ?? "default",
  OPERATOR_ACK_PROJECT: "multi-tenant-saas",
  SAAS_LOCAL_HTTPS: "1",
};
function operator(...args) {
  return command(process.execPath, ["scripts/operations.mjs", ...args], {
    env: operatorEnv,
  });
}
console.log("Recovery drill: authenticated fixture; creating backup.");
operator("backup", backup);
console.log(
  "Recovery drill: backup complete; applying post-backup security changes.",
);
// True post-backup security changes: transfer, depart and advance the account epoch.
const org = await request(`/organizations/${account.organization}`);
assert.equal(org.status, 200);
const version = (await org.json()).version;
assert.equal(
  (
    await request(
      `/organizations/${account.organization}/ownership-transfer`,
      "POST",
      { userId: account.target, expectedVersion: version },
    )
  ).status,
  200,
);
assert.equal(
  (await request(`/organizations/${account.organization}/leave`, "POST"))
    .status,
  204,
);
assert.equal((await request("/auth/logout-all", "POST")).status, 204);
operator("snapshot", proof);
const approved = createHash("sha256")
  .update(await readFile(proof))
  .digest("hex");
console.log(
  "Recovery drill: newer access evidence captured; restoring under quarantine.",
);
operator("restore", backup, proof, approved);
console.log("Recovery drill: closed restore complete; verifying sanitization.");
assert.equal(
  Number(
    sql(
      "select count(*) from pg_roles where rolname in ('app_web','app_mailer') and rolcanlogin;",
    ),
  ),
  0,
);
assert.equal(Number(sql("select count(*) from identity.auth_sessions;")), 0);
assert.equal(Number(sql("select count(*) from identity.spring_session;")), 0);
assert.equal(
  Number(
    sql("select count(*) from identity.users where not must_reset_password;"),
  ),
  0,
);
assert.equal(
  Number(sql("select count(*) from identity.tokens where state='PENDING';")),
  0,
);
assert.equal(
  Number(sql("select count(*) from app.invitations where state='PENDING';")),
  0,
);
assert.equal(
  Number(
    sql(
      "select count(*) from delivery.email_outbox where payload is not null or nonce is not null or key_id is not null or state in ('PENDING','PROCESSING');",
    ),
  ),
  0,
);
for (const service of ["frontend", "backend"]) {
  const id = command("docker", [
    "compose",
    "-f",
    "compose.yaml",
    "ps",
    "-aq",
    service,
  ]).trim();
  assert.ok(id);
  assert.equal(
    command("docker", ["inspect", id, "--format", "{{.State.Running}}"]).trim(),
    "false",
  );
}
operator("release", backup, proof, approved);
console.log(
  "Recovery drill: verified release complete; checking old credentials and fresh SMTP reset.",
);
assert.equal(
  (await request("/me", "GET", undefined, { Cookie: oldCookie })).status,
  401,
);
await login("Portfolio-Test-2026!", 401);
await refresh();
assert.equal(
  (await request("/auth/forgot-password", "POST", { email: account.email }))
    .status,
  202,
);
let messageId;
const deadline = Date.now() + 30000;
while (!messageId && Date.now() < deadline) {
  const r = await fetch("http://127.0.0.1:8025/api/v1/messages", {
    signal: AbortSignal.timeout(10000),
  });
  assert.equal(r.status, 200);
  const messages = (await r.json()).messages;
  messageId = messages.find(
    (m) =>
      m.Subject === "Reset your password" &&
      m.To.some((t) => t.Address === account.email),
  )?.ID;
  if (!messageId) await new Promise((r) => setTimeout(r, 200));
}
assert.ok(messageId, "Fresh SMTP recovery email must arrive.");
const message = await (
  await fetch(`http://127.0.0.1:8025/api/v1/message/${messageId}`)
).json();
const link = message.Text.match(/https?:\/\/[^\s]+/u)?.[0];
assert.ok(link);
assert.equal(new URL(link).origin, origin);
const token = new URLSearchParams(new URL(link).hash.slice(1)).get("token");
assert.ok(token);
const recovered = `Recovered-${randomUUID()}!`;
assert.equal(
  (
    await request("/auth/reset-password", "POST", {
      token,
      password: recovered,
    })
  ).status,
  204,
);
assert.equal(
  (await request("/me")).status,
  401,
  "Token consumption never automatically logs in.",
);
await login(recovered, 200);
assert.equal(
  (await request(`/organizations/${account.organization}`)).status,
  404,
  "Former owner must remain removed after restore.",
);
const retained = await request(`/organizations/${account.retained}`);
assert.equal(retained.status, 200);
assert.equal((await retained.json()).ownerUserId, account.actor);
const owners = JSON.parse(
  sql(
    "select json_agg(row_to_json(t))::text from (select id::text,owner_user_id::text as owner from app.organizations) t;",
  ),
);
assert.equal(
  owners.find((o) => o.id === account.organization).owner,
  account.target,
);
console.log(
  "PASS: disposable full-stack backup -> transfer/departure/epoch change -> quarantined restore -> verified reopen -> old cookie/password denied -> fresh SMTP reset -> retained/revoked tenant checks.",
);
