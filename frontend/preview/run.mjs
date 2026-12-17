import { spawn, spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { access, mkdtemp, rmdir, unlink } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";
import QRCode from "qrcode";
import { permittedPeers, startGateway } from "./gateway.mjs";
import { startLocalMockZac } from "./zac-mock.mjs";

const { values } = parseArgs({
  options: {
    host: { type: "string", default: "127.0.0.1" },
    port: { type: "string", default: "0" },
    minutes: { type: "string", default: "15" },
    test: { type: "boolean", default: false },
    "pc-demo": { type: "boolean", default: false },
    "zac-mock": { type: "boolean", default: false },
  },
});
const host = values.host;
const port = Number(values.port);
const minutes = Number(values.minutes);
if (
  !Number.isInteger(port) ||
  port < 0 ||
  port > 65535 ||
  !Number.isInteger(minutes) ||
  minutes < 1 ||
  minutes > 20 ||
  (values.test && host !== "127.0.0.1")
) {
  throw new Error(
    "Use a valid port, 1–20 minutes, and loopback for automated tests.",
  );
}
if (values["pc-demo"] && (!values.test || !values["zac-mock"])) {
  throw new Error("Use --pc-demo together with --test and --zac-mock.");
}
permittedPeers(host);

const frontend = fileURLToPath(new URL("../", import.meta.url));
const builtJar = fileURLToPath(
  new URL(
    "../../backend/target/attendance-backend-0.2.0-SNAPSHOT.jar",
    import.meta.url,
  ),
);
const jar = values["pc-demo"]
  ? builtJar
  : (process.env.ATTENDANCE_PREVIEW_JAR ?? builtJar);
await access(jar);
const java = values["pc-demo"]
  ? "java"
  : (process.env.ATTENDANCE_PREVIEW_JAVA ?? "java");

const localDockerEnvironment = Object.fromEntries(
  Object.entries(process.env).filter(
    ([key]) => key !== "DOCKER_HOST" && key !== "DOCKER_CONTEXT",
  ),
);

function docker(
  args,
  { env = localDockerEnvironment, allowFailure = false, timeout = 10000 } = {},
) {
  const result = spawnSync("docker", args, {
    encoding: "utf8",
    env,
    timeout,
    windowsHide: true,
  });
  if (allowFailure) return result.status === 0;
  if (result.status !== 0) {
    throw new Error(
      "Docker " +
        args[0] +
        " failed. Verify the local engine and postgres:17.12 image.",
    );
  }
  return result.stdout.trim();
}

const engine = docker([
  "context",
  "inspect",
  "--format",
  "{{.Endpoints.docker.Host}}",
]);
if (!/^(npipe|unix):\/\//.test(engine))
  throw new Error("Use a local Docker engine.");

let stopped = false;
let resolveStop;
let batchProcess;
let mockZac;
let demoDatabase;
let demoDatabaseEnvironment;
let demoJavaEnvironment;
let employeeEnvironment;
let observerEnvironment;
let qrKey;
let previewMode = values["zac-mock"];
let batchStartingRequestCount = 0;
const mockZacRequests = [];
const stopRequested = new Promise((resolve) => {
  resolveStop = resolve;
});
function requestStop() {
  stopped = true;
  resolveStop();
}
const stopOnInput = (chunk) => {
  for (const line of chunk.toString().split(/\r?\n/)) {
    const command = line.trim().toLowerCase();
    if (command === "stop") {
      requestStop();
    } else if (command === "batch") {
      void runDemoBatchOnce().catch((error) => {
        console.error("The one-shot batch could not complete:", error.message);
      });
    } else if (command === "seed-past") {
      try {
        seedPastPendingCheckIn();
      } catch (error) {
        console.error(
          "Could not seed the fixed-date fictional row:",
          error.message,
        );
      }
    }
  }
};
process.on("SIGINT", requestStop);
process.on("SIGTERM", requestStop);
if (!values.test) process.stdin.on("data", stopOnInput);

async function until(ready, message) {
  const deadline = Date.now() + 30000;
  while (!stopped && Date.now() < deadline) {
    const result = await ready();
    if (result) return result;
    await sleep(300);
  }
  throw new Error(stopped ? "Preview was stopped." : message);
}

function runPlaywright(env, playwrightArguments = []) {
  const cli = fileURLToPath(
    new URL("../node_modules/@playwright/test/cli.js", import.meta.url),
  );
  return new Promise((resolve, reject) => {
    const runner = spawn(
      process.execPath,
      [cli, "test", ...playwrightArguments],
      {
        cwd: frontend,
        env,
        stdio: "inherit",
        windowsHide: true,
      },
    );
    runner.once("error", reject);
    runner.once("exit", (code) => resolve(code ?? 1));
    void stopRequested.then(() => runner.kill());
  });
}

const secret = (bytes) => randomBytes(bytes).toString("base64url");
const runId = randomBytes(12).toString("hex");
const database = "attendance_preview_" + runId;
const password = secret(24);
qrKey = secret(32);
const accessKey = secret(32);
const limitedAccessKey = secret(32);
const tokens = Object.fromEntries(
  [
    "a",
    "b",
    "manager",
    "admin",
    "scoped-admin",
    "unassigned",
    "section-manager",
    "division-head",
    "team-lead",
    "organizer",
    "combined",
    "pending",
  ].map((employee) => [employee, secret(32)]),
);
employeeEnvironment = Object.fromEntries(
  Object.entries(tokens).map(([employee, token]) => [
    employee === "pending"
      ? "ATTENDANCE_DEV_TOKEN_ZAC_PENDING"
      : "ATTENDANCE_DEV_TOKEN_" + employee.toUpperCase().replaceAll("-", "_"),
    token,
  ]),
);
observerEnvironment = { ATTENDANCE_DEV_TOKEN_OBSERVER: secret(32) };
let container;
let backend;
let gateway;
let limitedGateway;
let qrFile;
let qrDirectory;
let deadline;

function seedPastPendingCheckIn() {
  if (!previewMode || !demoDatabase) {
    console.error("Start preview with --zac-mock before using seed-past.");
    return;
  }
  if (batchProcess) {
    console.error("Wait for the current batch command to finish first.");
    return;
  }

  const date = "2024-01-08";
  const sql =
    `WITH pending AS MATERIALIZED (\n` +
    `  SELECT id FROM employee_external_identities\n` +
    `  WHERE tenant_id = '10000000-0000-4000-8000-000000000001'\n` +
    `    AND object_id = '20000000-0000-4000-8000-000000000011'\n` +
    `    AND state = 'pending'\n` +
    `), inserted AS (\n` +
    `  INSERT INTO attendance_check_ins (employee_id, attendance_date, checked_at)\n` +
    `  SELECT id, DATE '${date}', TIMESTAMPTZ '${date} 09:00:00+09:00' FROM pending\n` +
    `  ON CONFLICT (employee_id, attendance_date) DO NOTHING\n` +
    `  RETURNING attendance_date\n` +
    `)\n` +
    `SELECT 'inserted:' || attendance_date::text FROM inserted\n` +
    `UNION ALL SELECT 'no-pending-identity' WHERE NOT EXISTS (SELECT 1 FROM pending)\n` +
    `UNION ALL SELECT 'already-present' WHERE EXISTS (SELECT 1 FROM pending)\n` +
    `  AND NOT EXISTS (SELECT 1 FROM inserted);`;
  const result = docker([
    "exec",
    demoDatabase.container,
    "psql",
    "-X",
    "-v",
    "ON_ERROR_STOP=1",
    "-U",
    "attendance_preview",
    "-d",
    demoDatabase.name,
    "-At",
    "-c",
    sql,
  ]);
  const outcome = result.split(/\r?\n/).at(-1)?.trim();
  if (outcome?.startsWith("inserted:")) {
    console.log(
      "Added one fixed-date fictional check-in for the pending new hire: " +
        outcome.slice("inserted:".length) +
        " at 09:00 JST.",
    );
  } else if (outcome === "already-present") {
    console.log("The fixed-date fictional check-in already exists.");
  } else {
    console.error(
      "Sign in as the fictional new hire through the QR before using seed-past.",
    );
  }
}

async function runDemoBatchOnce() {
  if (!previewMode || !demoDatabase || !mockZac || !demoJavaEnvironment) {
    console.error("Start preview with --zac-mock before using batch.");
    return;
  }
  if (batchProcess) {
    console.error("A one-shot batch command is already running.");
    return;
  }

  batchStartingRequestCount = mockZac.requestCount();
  console.log(
    "Running one batch on the disposable DB with the local mock ZAC.",
  );
  batchProcess = spawn(
    java,
    [
      "-jar",
      jar,
      "--spring.config.location=classpath:/",
      "--spring.profiles.active=dev,zac-mock",
      "--spring.main.web-application-type=none",
      "--attendance.zac-mock.base-url=" + mockZac.baseUrl,
      "--attendance.zac-batch.run-once=true",
    ],
    {
      windowsHide: true,
      stdio: ["ignore", "inherit", "inherit"],
      env: {
        ...demoJavaEnvironment,
        ...demoDatabaseEnvironment,
        ...employeeEnvironment,
        ...observerEnvironment,
        ATTENDANCE_DEV_QR_KEY: qrKey,
      },
    },
  );
  const child = batchProcess;
  const exitCode = await new Promise((resolve) => {
    child.once("error", (error) => {
      console.error("Could not start the one-shot Java batch:", error.message);
      resolve(1);
    });
    child.once("exit", (code) => resolve(code ?? 1));
  });
  if (mockZac.requestCount() === batchStartingRequestCount)
    console.log("Mock ZAC received no request in this run.");
  if (exitCode !== 0)
    console.error("The one-shot batch exited with code " + exitCode + ".");
  else {
    const counts = docker([
      "exec",
      demoDatabase.container,
      "psql",
      "-X",
      "-v",
      "ON_ERROR_STOP=1",
      "-U",
      "attendance_preview",
      "-d",
      demoDatabase.name,
      "-At",
      "-c",
      "SELECT count(*)::text || '|' || COALESCE(sum(attempt_count), 0)::text " +
        "FROM zac_attendance_sync_state;",
    ]);
    const [stateRows, attemptCount] = counts.split("|");
    console.log(
      "Disposable DB sync states: " +
        (stateRows ?? "?") +
        "; recorded send attempts: " +
        (attemptCount ?? "?"),
    );
  }
  batchProcess = undefined;
}

try {
  container = docker(
    [
      "run",
      "--detach",
      "--rm",
      "--pull",
      "never",
      "--name",
      "attendance-preview-" + runId,
      "--memory",
      "384m",
      "--cpus",
      "1",
      "--shm-size",
      "32m",
      "--tmpfs",
      "/var/lib/postgresql/data:rw,size=256m",
      "--publish",
      "127.0.0.1::5432",
      "--env",
      "POSTGRES_DB=" + database,
      "--env",
      "POSTGRES_USER=attendance_preview",
      "--env",
      "POSTGRES_PASSWORD",
      "postgres:17.12",
    ],
    { env: { ...localDockerEnvironment, POSTGRES_PASSWORD: password } },
  );
  if (!/^[a-f0-9]{64}$/.test(container))
    throw new Error("Could not verify the temporary container ID.");

  await until(
    () =>
      docker(
        [
          "exec",
          container,
          "pg_isready",
          "-q",
          "-h",
          "127.0.0.1",
          "-U",
          "attendance_preview",
          "-d",
          database,
        ],
        { allowFailure: true, timeout: 3000 },
      ),
    "The disposable database did not become ready.",
  );
  const published = docker(["port", container, "5432/tcp"]).match(
    /^127\.0\.0\.1:(\d+)$/,
  );
  if (!published)
    throw new Error("The disposable database is not published to loopback.");

  demoDatabase = { container, name: database };
  demoDatabaseEnvironment = {
    ATTENDANCE_DB_URL:
      "jdbc:postgresql://127.0.0.1:" + published[1] + "/" + database,
    ATTENDANCE_DB_USER: "attendance_preview",
    ATTENDANCE_DB_PASSWORD: password,
  };
  demoJavaEnvironment = Object.fromEntries(
    Object.entries(localDockerEnvironment).filter(
      ([key]) =>
        !/^(?:SPRING_|SERVER_|ATTENDANCE_|JAVA_TOOL_OPTIONS$|_JAVA_OPTIONS$|JDK_JAVA_OPTIONS$)/i.test(
          key,
        ),
    ),
  );

  if (values["zac-mock"]) {
    mockZac = await startLocalMockZac(({ requestCount, entries }) => {
      mockZacRequests.push(entries);
      console.log(
        "Local mock ZAC request " +
          requestCount +
          ": " +
          JSON.stringify(entries),
      );
    });
    console.log(
      "Local mock ZAC ready at " + mockZac.baseUrl + " (loopback only).",
    );
  }

  const javaArguments = [
    "-jar",
    jar,
    "--spring.config.location=classpath:/",
    "--spring.profiles.active=" + (values["zac-mock"] ? "dev,zac-mock" : "dev"),
    "--server.address=127.0.0.1",
    "--server.port=0",
  ];
  if (mockZac)
    javaArguments.push("--attendance.zac-mock.base-url=" + mockZac.baseUrl);
  backend = spawn(java, javaArguments, {
    windowsHide: true,
    stdio: ["ignore", "pipe", "pipe"],
    env: {
      ...demoJavaEnvironment,
      ...demoDatabaseEnvironment,
      ...employeeEnvironment,
      ...observerEnvironment,
      ATTENDANCE_DEV_QR_KEY: qrKey,
    },
  });
  let backendOutput = "";
  let startupFailure;
  backend.on("error", () => {
    startupFailure = "Could not start Java 21.";
  });
  backend.stdout.on("data", (chunk) => {
    backendOutput = (backendOutput + chunk).slice(-16000);
  });
  backend.stderr.on("data", (chunk) => {
    backendOutput = (backendOutput + chunk).slice(-16000);
  });
  const backendPort = await until(async () => {
    if (startupFailure || backend.exitCode !== null) {
      const diagnostic = backendOutput.split(/\r?\n/).slice(-18).join("\n");
      throw new Error(
        (startupFailure ?? "The Java backend stopped during startup.") +
          (diagnostic ? "\n" + diagnostic : ""),
      );
    }
    const listening = backendOutput.match(/Tomcat started on port (\d+) /)?.[1];
    if (listening) {
      const ready = await fetch(
        "http://127.0.0.1:" + listening + "/health/ready",
        { signal: AbortSignal.timeout(2000) },
      ).catch(() => null);
      if (ready?.ok) return listening;
    }
  }, "The Java backend did not become ready.");

  const previewSettings = {
    backendPort,
    tokens,
    expiresAt: Date.now() + minutes * 60000,
  };
  if (values.test || host !== "127.0.0.1") {
    limitedGateway = await startGateway({
      ...previewSettings,
      host,
      port,
      accessKey: limitedAccessKey,
      managementEnabled: false,
      onActivity: values.test
        ? undefined
        : ({ peer, action, employee, status }) => {
            if (peer === "lan")
              console.log(
                "LAN " + action + " " + (employee ?? "-") + " HTTP " + status,
              );
          },
    });
  }
  gateway = await startGateway({
    ...previewSettings,
    host: "127.0.0.1",
    port: limitedGateway ? 0 : port,
    accessKey,
    attendanceOrigin: values.test ? undefined : limitedGateway?.origin,
  });
  const link =
    gateway.origin + "/#" + new URLSearchParams({ access: accessKey });
  const ready = await fetch(gateway.origin, {
    signal: AbortSignal.timeout(3000),
  });
  if (!ready.ok)
    throw new Error("The built preview did not respond successfully.");
  console.log(
    "Preview ready at " + gateway.origin + " (development data only).",
  );

  if (values.test) {
    const testEnvironment = {
      ...demoJavaEnvironment,
      ATTENDANCE_TEST_ORIGIN: gateway.origin,
      ATTENDANCE_TEST_LIMITED_ORIGIN: limitedGateway.origin,
      ATTENDANCE_TEST_ACCESS: accessKey,
      ATTENDANCE_TEST_LIMITED_ACCESS: limitedAccessKey,
      ATTENDANCE_TEST_BACKEND_ORIGIN: "http://127.0.0.1:" + backendPort,
      ATTENDANCE_TEST_ADMIN_TOKEN: tokens.admin,
      ATTENDANCE_TEST_DB_CONTAINER: container,
      ATTENDANCE_TEST_DB_NAME: database,
      ATTENDANCE_TEST_PC_DEMO: values["pc-demo"] ? "true" : "false",
    };
    if (values["pc-demo"]) {
      Object.assign(testEnvironment, {
        ATTENDANCE_TEST_BATCH_JAR: jar,
        ATTENDANCE_TEST_BATCH_JAVA: java,
        ATTENDANCE_TEST_BATCH_MOCK_URL: mockZac.baseUrl,
        ATTENDANCE_TEST_BATCH_DB_URL: demoDatabaseEnvironment.ATTENDANCE_DB_URL,
        ATTENDANCE_TEST_BATCH_DB_USER:
          demoDatabaseEnvironment.ATTENDANCE_DB_USER,
        ATTENDANCE_TEST_BATCH_DB_PASSWORD:
          demoDatabaseEnvironment.ATTENDANCE_DB_PASSWORD,
        ATTENDANCE_TEST_BATCH_RUNTIME_ENV: JSON.stringify({
          ...employeeEnvironment,
          ...observerEnvironment,
          ATTENDANCE_DEV_QR_KEY: qrKey,
        }),
      });
    }
    process.exitCode = await runPlaywright(
      testEnvironment,
      values["pc-demo"] ? ["e2e/zac-batch-demo.spec.ts", "--headed"] : [],
    );
    if (values["pc-demo"] && process.exitCode === 0) {
      const rows = mockZacRequests.flat();
      // Compare both wire timestamps with the two original database values, including microseconds.
      const originalTimes = docker([
        "exec",
        container,
        "psql",
        "-X",
        "-v",
        "ON_ERROR_STOP=1",
        "-U",
        "attendance_preview",
        "-d",
        database,
        "-At",
        "-c",
        `
        SELECT to_char(c.checked_at AT TIME ZONE 'Asia/Tokyo','YYYY-MM-DD"T"HH24:MI:SS.US') || '+09:00'
        FROM attendance_check_ins c JOIN employees e ON e.id=c.employee_id
        WHERE e.source_employee_code='DEMO-011' ORDER BY c.checked_at`,
      ]).split(/\r?\n/);
      const submittedTimes = rows
        .map((row) =>
          row.checkedAtJst.replace(
            /(?:\.(\d{1,6}))?\+09:00$/,
            (_, digits = "") => "." + digits.padEnd(6, "0") + "+09:00",
          ),
        )
        .sort();
      const validDemoRequest =
        mockZac.requestCount() === 1 &&
        rows.length === 2 &&
        originalTimes.length === 2 &&
        originalTimes.every(
          (value, index) => submittedTimes[index] === value,
        ) &&
        rows.every((row) => row.employeeCode === "DEMO-011") &&
        rows.every((row) => row.entryKind === "OFFICE_CHECK_IN") &&
        rows.some((row) => row.checkedAtJst === "2024-01-08T09:00:00+09:00");
      if (!validDemoRequest) {
        console.error(
          "PC-only demo expected exactly one mock ZAC request containing the fixed past row and today's employee-code rows.",
        );
        process.exitCode = 1;
      } else {
        console.log(
          "PC-only flow verified: one mock ZAC request with two original JST timestamps for DEMO-011.",
        );
      }
    }
  } else {
    console.log("Desktop demo: " + link);
    if (limitedGateway) {
      const accessLink =
        limitedGateway.origin +
        "/#" +
        new URLSearchParams({ access: limitedAccessKey });
      qrDirectory = await mkdtemp(join(tmpdir(), "attendance-phone-"));
      qrFile = join(qrDirectory, "preview-access.png");
      await QRCode.toFile(qrFile, accessLink, {
        width: 540,
        margin: 4,
        errorCorrectionLevel: "M",
      });
      console.log(
        JSON.stringify({
          origin: limitedGateway.origin,
          accessQrFile: qrFile,
          expiresInMinutes: minutes,
        }),
      );
    }
    if (values["zac-mock"]) {
      console.log(
        "Commands: seed-past adds a fixed-date fictional pending check-in; batch runs ZacAttendanceBatchService.runOnce() once; stop cleans up.",
      );
    } else {
      console.log("Type stop and press Enter, or press Ctrl+C, to shut down.");
    }
    await Promise.race([
      stopRequested,
      new Promise((resolve) => {
        deadline = setTimeout(resolve, minutes * 60000);
      }),
    ]);
  }
} finally {
  clearTimeout(deadline);
  if (limitedGateway) await limitedGateway.close();
  if (gateway) await gateway.close();
  if (batchProcess && batchProcess.exitCode === null) {
    const closed = once(batchProcess, "close").catch(() => {});
    batchProcess.kill();
    await Promise.race([closed, sleep(4000, null, { ref: false })]);
  }
  if (
    backend &&
    backend.pid &&
    backend.exitCode === null &&
    backend.signalCode === null
  ) {
    const closed = once(backend, "close").catch(() => {});
    backend.kill();
    await Promise.race([closed, sleep(4000, null, { ref: false })]);
  }
  if (/^[a-f0-9]{64}$/.test(container ?? "")) {
    const finished = docker(["stop", "--time", "3", container], {
      allowFailure: true,
    });
    if (!finished) {
      console.error(
        "Could not stop the temporary attendance-preview-" +
          runId +
          " container.",
      );
      process.exitCode = 1;
    }
  }
  if (mockZac) await mockZac.close();
  if (qrFile)
    await unlink(qrFile).catch((error) => {
      if (error.code !== "ENOENT") throw error;
    });
  if (qrDirectory) await rmdir(qrDirectory);
  process.stdin.off("data", stopOnInput);
  process.stdin.pause();
  console.log("Preview stopped.");
}
