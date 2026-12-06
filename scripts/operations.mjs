#!/usr/bin/env node
// Offline Docker operator workflow. Never evaluates .env or logs credentials/payloads.
import { execFileSync } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import { createReadStream } from "node:fs";
import { readFile, writeFile, open, stat } from "node:fs/promises";
import { resolve, dirname } from "node:path";
import { fileURLToPath } from "node:url";
const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
process.chdir(root);
const [action, backupArg, proofArg, approved] = process.argv.slice(2);
function requireValue(ok, message) {
  if (!ok) throw new Error(message);
}
function docker(args, options = {}) {
  try {
    return execFileSync("docker", args, {
      encoding: "utf8",
      maxBuffer: 8_000_000,
      stdio: ["pipe", "pipe", "pipe"],
      ...options,
    });
  } catch {
    throw new Error(
      "Docker operation failed; keep the restore quarantined and inspect the operator runbook.",
    );
  }
}
const compose = (...args) => docker(["compose", "-f", "compose.yaml", ...args]);
function sql(query) {
  return docker(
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
  );
}
async function sha(path) {
  const hash = createHash("sha256");
  for await (const chunk of createReadStream(path)) hash.update(chunk);
  return hash.digest("hex");
}
async function evidence(backup, proof) {
  const meta = JSON.parse(await readFile(`${backup}.json`, "utf8"));
  requireValue(
    meta.format === 1 &&
      meta.archiveSha === (await sha(backup)) &&
      typeof meta.completedAt === "string",
    "Backup receipt missing or digest mismatch.",
  );
  requireValue(
    typeof approved === "string" &&
      /^[a-f0-9]{64}$/.test(approved) &&
      approved === (await sha(proof)),
    "An operator-reviewed proof digest is required.",
  );
  requireValue((await stat(proof)).size <= 5_000_000, "Evidence is too large.");
  return meta;
}
async function operator(command, proof, meta) {
  const values = process.env.OPERATOR_DB_PASSWORD
    ? {}
    : Object.fromEntries(
        (await readFile(".env", "utf8"))
          .split("\n")
          .filter((l) => l && !l.startsWith("#"))
          .map((l) => {
            const i = l.indexOf("=");
            return [l.slice(0, i), l.slice(i + 1)];
          }),
      );
  const password = process.env.OPERATOR_DB_PASSWORD ?? values.POSTGRES_PASSWORD;
  requireValue(password, "Operator credential is unavailable.");
  const env = {
    ...process.env,
    OPERATOR_DATABASE_URL: "jdbc:postgresql://postgres:5432/saas",
    OPERATOR_DB_USER: "bootstrap_admin",
    OPERATOR_DB_PASSWORD: password,
  };
  const args = [
    "run",
    "--rm",
    "--network",
    "multi-tenant-saas_default",
    "--read-only",
    "--tmpfs",
    "/tmp",
    "--cap-drop",
    "ALL",
    "-e",
    "OPERATOR_DATABASE_URL",
    "-e",
    "OPERATOR_DB_USER",
    "-e",
    "OPERATOR_DB_PASSWORD",
  ];
  if (proof) args.push("-i");
  args.push(
    process.env.BACKEND_IMAGE ?? "multi-tenant-saas-backend:local",
    "com.acme.saas.platform.recovery.RecoveryMain",
    command,
  );
  if (proof) args.push("-", approved, meta.completedAt);
  return docker(args, {
    env,
    input: proof ? await readFile(proof, "utf8") : undefined,
  });
}
try {
  requireValue(
    process.env.DOCKER_CONTEXT,
    "Set the explicit dedicated DOCKER_CONTEXT.",
  );
  requireValue(
    !process.env.COMPOSE_PROJECT_NAME ||
      process.env.COMPOSE_PROJECT_NAME === "multi-tenant-saas",
    "Use the dedicated multi-tenant-saas Compose project.",
  );
  requireValue(
    ["backup", "snapshot", "restore", "release"].includes(action),
    "Usage: operations.mjs backup FILE | snapshot FILE | restore BACKUP PROOF APPROVED_SHA | release BACKUP PROOF APPROVED_SHA",
  );
  requireValue(backupArg, "An output or backup path is required.");
  const backup = resolve(backupArg);
  if (action === "backup") {
    const output = await open(backup, "wx", 0o600);
    try {
      docker(
        [
          "compose",
          "-f",
          "compose.yaml",
          "exec",
          "-T",
          "postgres",
          "pg_dump",
          "-U",
          "bootstrap_admin",
          "-Fc",
          "saas",
        ],
        { encoding: undefined, stdio: ["ignore", output.fd, "pipe"] },
      );
    } finally {
      await output.close();
    }
    const completed = JSON.parse(
      sql("select json_build_object('completedAt',clock_timestamp())::text;"),
    );
    await writeFile(
      `${backup}.json`,
      JSON.stringify({
        format: 1,
        archiveSha: await sha(backup),
        completedAt: completed.completedAt,
      }) + "\n",
      { flag: "wx", mode: 0o600 },
    );
    console.log(
      "Backup and completion receipt written. Store encrypted off-host; protect keys separately.",
    );
  } else if (action === "snapshot") {
    await writeFile(backup, await operator("snapshot"), {
      flag: "wx",
      mode: 0o600,
    });
    console.log(
      "ACL/security snapshot written for independent operator review. It must postdate the completed backup.",
    );
  } else {
    requireValue(
      process.env.OPERATOR_ACK_PROJECT === "multi-tenant-saas",
      "Set OPERATOR_ACK_PROJECT=multi-tenant-saas before restore/release.",
    );
    requireValue(
      proofArg,
      "An independently reviewed access snapshot is required.",
    );
    const proof = resolve(proofArg),
      meta = await evidence(backup, proof);
    if (action === "restore") {
      compose("stop", "frontend", "backend");
      sql(
        "begin;alter role app_web nologin;alter role app_mailer nologin;commit;select pg_terminate_backend(pid) from pg_stat_activity where usename in ('app_web','app_mailer');",
      );
      const deadline = Date.now() + 30000;
      while (
        Number(
          sql(
            "select count(*) from pg_stat_activity where usename in ('app_web','app_mailer');",
          ).trim(),
        ) !== 0
      ) {
        requireValue(
          Date.now() < deadline,
          "Runtime sessions did not drain; quarantine remains.",
        );
        await new Promise((r) => setTimeout(r, 100));
      }
      await operator("check-quarantine");
      const remote = `/tmp/saas-restore-${randomUUID()}.dump`;
      compose("cp", backup, `postgres:${remote}`);
      try {
        compose(
          "exec",
          "-T",
          "postgres",
          "pg_restore",
          "-U",
          "bootstrap_admin",
          "--clean",
          "--if-exists",
          "--exit-on-error",
          "-d",
          "saas",
          remote,
        );
      } finally {
        compose("exec", "-T", "postgres", "rm", "-f", remote);
      }
      await operator("reconcile", proof, meta);
      console.log(
        "Restore sanitized and reconciled. Proxy/backend remain stopped; runtime roles remain NOLOGIN. Review before release.",
      );
    } else {
      requireValue(
        process.env.PUBLIC_ORIGIN?.startsWith("https://") &&
          process.env.TLS_CERT_FILE &&
          process.env.TLS_KEY_FILE &&
          process.env.SMTP_HOST,
        "Set the complete HTTPS production configuration before release.",
      );
      await operator("release", proof, meta);
      const files = [
        "compose",
        "-f",
        "compose.yaml",
        "-f",
        "compose.production.yaml",
      ];
      if (process.env.SAAS_LOCAL_HTTPS === "1")
        files.push("-f", "compose.https-test.yaml", "--profile", "dev");
      docker([
        ...files,
        "up",
        "--wait",
        "--wait-timeout",
        "180",
        "backend",
        "frontend",
      ]);
      console.log(
        "Verified release completed. Users must recover credentials before login; old tokens and emails remain invalid.",
      );
    }
  }
} catch (error) {
  console.error(
    error instanceof Error
      ? error.message
      : "Operator workflow failed; keep quarantine.",
  );
  process.exitCode = 1;
}
