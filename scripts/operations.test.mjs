import { test } from "node:test";
import assert from "node:assert/strict";
import {
  mkdtemp,
  mkdir,
  writeFile,
  readFile,
  stat,
  rm,
} from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
async function fixture() {
  const dir = await mkdtemp(join(tmpdir(), "project4-operator-")),
    bin = join(dir, "bin"),
    log = join(dir, "calls.jsonl");
  await mkdir(bin);
  await writeFile(
    join(bin, "docker"),
    `#!${process.execPath}\nimport fs from 'node:fs';
const args=process.argv.slice(2);let input='';if(args.includes('psql'))input=fs.readFileSync(0,'utf8');
const kind=input.includes('nologin')?'quarantine':input.includes('count(*)')?'drain':args.includes('pg_restore')?'restore':args[0]==='run'?args[args.indexOf('com.acme.saas.platform.recovery.RecoveryMain')+1]:'docker';
fs.appendFileSync(process.env.OPS_TEST_LOG,JSON.stringify({args,kind})+'\\n');
if(kind==='restore'&&process.env.OPS_TEST_FAIL==='restore')process.exit(1);
if(kind==='release'&&process.env.OPS_TEST_FAIL==='release')process.exit(1);
if(args.includes('pg_dump'))process.stdout.write('disposable backup stream');
if(input.includes('json_build_object'))process.stdout.write(JSON.stringify({completedAt:new Date().toISOString()})+'\\n');
if(kind==='drain')process.stdout.write('0\\n');
if(kind==='snapshot')process.stdout.write(JSON.stringify({format:1,capturedAt:new Date().toISOString(),users:[]})+'\\n');
if(kind==='reconcile'||kind==='release')process.stdout.write('{"verified":true}\\n');
`,
    { mode: 0o700 },
  );
  const env = {
    ...process.env,
    PATH: `${bin}:${process.env.PATH}`,
    DOCKER_CONTEXT: "disposable-command-fixture",
    OPERATOR_ACK_PROJECT: "multi-tenant-saas",
    OPERATOR_DB_PASSWORD: "disposable-fixture-only",
    OPS_TEST_LOG: log,
    PUBLIC_ORIGIN: "https://127.0.0.1:8443",
    TLS_CERT_FILE: "/disposable/cert",
    TLS_KEY_FILE: "/disposable/key",
    SMTP_HOST: "capture",
    SAAS_LOCAL_HTTPS: "1",
  };
  const run = (...args) =>
    spawnSync(
      process.execPath,
      [fileURLToPath(new URL("./operations.mjs", import.meta.url)), ...args],
      {
        env,
        encoding: "utf8",
        timeout: 15000,
      },
    );
  const calls = async () => {
    try {
      return (await readFile(log, "utf8"))
        .trim()
        .split("\n")
        .filter(Boolean)
        .map((l) => JSON.parse(l));
    } catch {
      return [];
    }
  };
  const backup = join(dir, "backup with spaces.dump"),
    proof = join(dir, "reviewed-proof.json");
  assert.equal(run("backup", backup).status, 0);
  assert.equal(run("snapshot", proof).status, 0);
  const approved = createHash("sha256")
    .update(await readFile(proof))
    .digest("hex");
  await writeFile(log, "");
  return { dir, backup, proof, approved, env, run, calls };
}
test("backup receipts and access snapshots are private and bound to the archive", async () => {
  const f = await fixture();
  try {
    for (const p of [f.backup, `${f.backup}.json`, f.proof])
      assert.equal((await stat(p)).mode & 0o777, 0o600);
    const receipt = JSON.parse(await readFile(`${f.backup}.json`, "utf8"));
    assert.equal(
      receipt.archiveSha,
      createHash("sha256")
        .update(await readFile(f.backup))
        .digest("hex"),
    );
    assert.ok(Date.parse(receipt.completedAt));
  } finally {
    await rm(f.dir, { recursive: true, force: true });
  }
});
test("restore stops runtime, quarantines roles, restores and reconciles without reopening", async () => {
  const f = await fixture();
  try {
    const result = f.run("restore", f.backup, f.proof, f.approved);
    assert.equal(result.status, 0, result.stderr);
    const calls = await f.calls(),
      kinds = calls.map((c) => c.kind);
    const stop = calls.findIndex((c) => c.args.includes("stop"));
    assert.ok(stop >= 0 && stop < kinds.indexOf("quarantine"));
    assert.ok(kinds.indexOf("quarantine") < kinds.indexOf("check-quarantine"));
    assert.ok(kinds.indexOf("check-quarantine") < kinds.indexOf("restore"));
    assert.ok(kinds.indexOf("restore") < kinds.indexOf("reconcile"));
    assert.ok(!kinds.includes("release"));
    assert.ok(!calls.some((c) => c.args.includes("up")));
    const operator = calls.find((c) => c.kind === "reconcile");
    assert.ok(operator.args.includes("-i"));
    assert.ok(operator.args.includes("--read-only"));
    assert.ok(!operator.args.includes("--privileged"));
    assert.ok(!JSON.stringify(calls).includes(f.env.OPERATOR_DB_PASSWORD));
  } finally {
    await rm(f.dir, { recursive: true, force: true });
  }
});
test("failed restore never invokes reconciliation or enables the runtime", async () => {
  const f = await fixture();
  try {
    f.env.OPS_TEST_FAIL = "restore";
    assert.equal(f.run("restore", f.backup, f.proof, f.approved).status, 1);
    const c = await f.calls();
    assert.ok(c.some((x) => x.kind === "quarantine"));
    assert.ok(
      !c.some(
        (x) =>
          ["release", "reconcile"].includes(x.kind) || x.args.includes("up"),
      ),
    );
  } finally {
    await rm(f.dir, { recursive: true, force: true });
  }
});
test("tampered archive or unapproved proof is refused before database changes", async () => {
  const f = await fixture();
  try {
    assert.equal(
      f.run("restore", f.backup, f.proof, "00".repeat(32)).status,
      1,
    );
    assert.equal((await f.calls()).length, 0);
    await writeFile(f.backup, "tampered");
    assert.equal(f.run("restore", f.backup, f.proof, f.approved).status, 1);
    assert.equal((await f.calls()).length, 0);
  } finally {
    await rm(f.dir, { recursive: true, force: true });
  }
});
test("runtime starts only after a successful verified release", async () => {
  const f = await fixture();
  try {
    f.env.OPS_TEST_FAIL = "release";
    assert.equal(f.run("release", f.backup, f.proof, f.approved).status, 1);
    assert.ok(!(await f.calls()).some((c) => c.args.includes("up")));
    await writeFile(join(f.dir, "calls.jsonl"), "");
    delete f.env.OPS_TEST_FAIL;
    assert.equal(f.run("release", f.backup, f.proof, f.approved).status, 0);
    const c = await f.calls();
    assert.ok(
      c.findIndex((x) => x.kind === "release") <
        c.findIndex((x) => x.args.includes("up")),
    );
    assert.ok(c.some((x) => x.args.includes("--wait")));
  } finally {
    await rm(f.dir, { recursive: true, force: true });
  }
});
