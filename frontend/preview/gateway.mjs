import { createServer } from "node:http";
import { randomBytes, timingSafeEqual } from "node:crypto";
import { once } from "node:events";
import { readFile, readdir } from "node:fs/promises";
import { networkInterfaces } from "node:os";
import { extname } from "node:path";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import QRCode from "qrcode";

const bodyLimit = 2048;
const backgroundLimit = 5 * 1024 * 1024;
const accessLogUploadLimit = 20 * 1024 * 1024;
const backgrounds = "/api/v1/admin/qr-print-backgrounds";
const backgroundImage =
  /^\/api\/v1\/admin\/qr-print-backgrounds\/[0-9a-f-]{36}$/i;
const cookieName = "attendance_preview";
const apiBase = "/api/v1/me/check-ins";
const attendanceQr = "/api/v1/admin/attendance-qr";
const accessLogImports = "/api/v1/admin/access-log-imports";
const eventAttendance = "/api/v1/me/event-attendances";
const eventAttendanceView = "/api/v1/event-attendance";
const eventAttendanceOccurrence =
  /^\/api\/v1\/event-attendance\/occurrences\/[^/]+(?:\/(export))?$/;
const eventSeriesExport =
  /^\/api\/v1\/event-attendance\/series\/[^/]+\/export$/;
const eventQrPath =
  /^\/api\/v1\/admin\/event-occurrences\/[^/]+\/qr(?:\/(rotate|audit))?$/;
const eventQrPrintPath =
  /^\/api\/v1\/admin\/event-occurrences\/[^/]+\/qr\/print-design$/;
const events = "/api/v1/admin/events";
const eventVisibilityPath =
  /^\/api\/v1\/admin\/(?:event-occurrences|event-series)\/[^/]+\/(hide|restore)$/;
const eventSeriesPath = /^\/api\/v1\/admin\/event-series\/[^/]+\/events$/;
const eventEditPath =
  /^\/api\/v1\/admin\/(?:event-series|event-occurrences)\/[^/]+$/;
const readActions = new Map([
  [apiBase, "history"],
  [apiBase + "/today", "today"],
  ["/api/v1/me", "profile"],
  ["/api/v1/team-attendance", "team-attendance"],
  ["/api/v1/access-log-reconciliation", "access-log-reconciliation"],
  [accessLogImports, "access-log-import-history"],
  [eventAttendanceView + "/series", "event-attendance-series"],
  ["/api/v1/admin/permissions", "permissions"],
  ["/api/v1/admin/permission-audit", "permission-audit"],
  [attendanceQr, "qr-status"],
  [attendanceQr + "/audit", "qr-audit"],
  [events, "event-list"],
  ["/api/v1/admin/event-occurrences/hidden", "event-hidden-list"],
  ["/api/v1/admin/event-series/hidden", "event-hidden-list"],
]);
const permissionPath =
  /^\/api\/v1\/admin\/employees\/[^/]+\/(?:administrator|event-organizer|view-grants\/[^/]+)$/;

class GatewayError extends Error {
  constructor(status, code) {
    super(code);
    this.status = status;
  }
}

function ipv4Number(address) {
  return (
    address
      .split(".")
      .reduce((result, byte) => (result << 8) | Number(byte), 0) >>> 0
  );
}

export function permittedPeers(host) {
  if (host === "127.0.0.1") return (peer) => peer === host;
  const privateAddress = /^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)/;
  const adapter = Object.values(networkInterfaces())
    .flat()
    .find(
      (entry) =>
        entry.family === "IPv4" && !entry.internal && entry.address === host,
    );
  if (!adapter || !privateAddress.test(host)) {
    throw new Error("Specify the PC's private IPv4 address or use 127.0.0.1.");
  }
  const mask = ipv4Number(adapter.netmask);
  return (peer) =>
    Boolean(
      peer &&
      privateAddress.test(peer) &&
      (ipv4Number(peer) & mask) === (ipv4Number(host) & mask),
    );
}

function json(res, status, value, type = "application/json") {
  res.writeHead(status, { "Content-Type": type + "; charset=utf-8" });
  res.end(JSON.stringify(value));
}

async function body(req) {
  if (
    !/^application\/json(?:\s*;|$)/i.test(req.headers["content-type"] ?? "")
  ) {
    throw new GatewayError(415, "unsupported_media_type");
  }
  return (await readBytes(req, bodyLimit, "invalid_request")).toString("utf8");
}

async function readBytes(req, limit, tooLarge) {
  let size = 0;
  const chunks = [];
  for await (const chunk of req.iterator({ destroyOnReturn: false })) {
    size += chunk.length;
    if (size > limit) {
      req.resume();
      throw new GatewayError(413, tooLarge);
    }
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
}

async function singleField(req, field) {
  const text = await body(req);
  let value;
  try {
    value = JSON.parse(text);
  } catch {
    throw new GatewayError(400, "invalid_request");
  }
  if (
    !value ||
    !Object.hasOwn(value, field) ||
    Object.keys(value).length !== 1
  ) {
    throw new GatewayError(400, "invalid_request");
  }
  return value[field];
}

function sessionFor(req, sessions) {
  const cookie = req.headers.cookie
    ?.split(";")
    .map((value) => value.trim())
    .find((value) => value.startsWith(cookieName + "="));
  return cookie ? sessions.get(cookie.slice(cookieName.length + 1)) : undefined;
}

async function assetsForBuild() {
  const dist = new URL("../dist/", import.meta.url);
  const assets = new Map([
    [
      "/",
      {
        content: await readFile(new URL("index.html", dist)),
        mime: "text/html; charset=utf-8",
      },
    ],
  ]);
  const dir = new URL("assets/", dist);
  const mimeTypes = {
    ".css": "text/css; charset=utf-8",
    ".js": "text/javascript; charset=utf-8",
  };
  for (const entry of await readdir(dir, { withFileTypes: true })) {
    const mime = mimeTypes[extname(entry.name)];
    if (entry.isFile() && mime) {
      assets.set("/assets/" + entry.name, {
        content: await readFile(new URL(entry.name, dir)),
        mime,
      });
    }
  }
  return assets;
}

export async function startGateway({
  host,
  port,
  backendPort,
  accessKey,
  tokens,
  expiresAt,
  onActivity,
  managementEnabled = true,
  attendanceOrigin,
}) {
  const peerAllowed = permittedPeers(host);
  const assets = await assetsForBuild();
  const sessions = new Map();
  const expectedKey = Buffer.from(accessKey);
  const canManage = host === "127.0.0.1" && managementEnabled;
  let origin;

  function activity(req, action, employee, status) {
    onActivity?.({
      peer: req.socket.remoteAddress === host ? "pc" : "lan",
      action,
      employee,
      status,
    });
  }

  async function forward(req, res, url, session, action) {
    const employee = session.employee;
    // A stale tab must not use credentials for the session's new employee.
    if (!employee || req.headers["x-demo-employee"] !== employee) {
      throw new GatewayError(401, "authentication_required");
    }
    const headers = { Authorization: "Bearer " + tokens[employee] };
    const withJson =
      action === "check-in" ||
      action === "event-attendance" ||
      action === "qr-rotate" ||
      action === "event-qr-rotate" ||
      action === "event-create" ||
      action === "event-edit" ||
      action === "qr-print-save" ||
      action === "organization-sync";
    const upload = action === "qr-background-upload";
    const accessLogUpload = action === "access-log-import";
    const payload = upload
      ? await readBytes(req, backgroundLimit, "qr_background_too_large")
      : accessLogUpload
        ? await readBytes(req, accessLogUploadLimit, "access_log_too_large")
        : withJson
          ? await body(req)
          : undefined;
    if (session.employee !== employee) {
      throw new GatewayError(401, "authentication_required");
    }
    if (withJson) headers["Content-Type"] = "application/json";
    if (upload)
      headers["Content-Type"] =
        req.headers["content-type"] ?? "application/octet-stream";
    if (accessLogUpload)
      headers["Content-Type"] = req.headers["content-type"] ?? "text/csv";
    let upstream;
    try {
      upstream = await fetch(
        "http://127.0.0.1:" + backendPort + url.pathname + url.search,
        {
          method: req.method,
          headers,
          body: payload,
          redirect: "error",
          signal: AbortSignal.timeout(
            action === "event-series-export" ? 60000 : 5000,
          ),
        },
      );
    } catch {
      throw new GatewayError(503, "service_unavailable");
    }
    if (
      (action === "qr-status" || action === "event-qr-status") &&
      upstream.ok
    ) {
      const { current, ...scope } = await upstream.json();
      if (current === null) {
        json(res, upstream.status, { ...scope, current });
      } else {
        const event = action === "event-qr-status";
        const url = new URL(
          event ? "/qr-event" : "/qr-check-in",
          attendanceOrigin ?? origin,
        );
        const fields = new URLSearchParams({ qr: current.token });
        if (event) fields.set("occurrence", scope.occurrence.id);
        url.hash = fields.toString();
        const qr = QRCode.create(url.href, {
          errorCorrectionLevel: "M",
        }).modules;
        const image = await QRCode.toDataURL(url.href, {
          width: 540,
          margin: 4,
          errorCorrectionLevel: "M",
        });
        json(res, upstream.status, {
          ...scope,
          current: {
            revision: current.revision,
            issuedAt: current.issuedAt,
            url: url.href,
            image,
            grid: { size: qr.size, cells: qr.data.join("") },
          },
        });
      }
    } else if (
      ["qr-issue", "qr-rotate", "event-qr-issue", "event-qr-rotate"].includes(
        action,
      ) &&
      upstream.ok
    ) {
      // The administrator can request the current image separately from the change.
      const { current } = await upstream.json();
      json(res, upstream.status, { revision: current.revision });
    } else if (
      (action === "event-attendance-export" ||
        action === "event-series-export") &&
      upstream.ok
    ) {
      const contentType = upstream.headers.get("content-type");
      const disposition = upstream.headers.get("content-disposition");
      if (!contentType || !disposition || !upstream.body) {
        throw new GatewayError(503, "service_unavailable");
      }
      const csv =
        action === "event-attendance-export"
          ? Buffer.from(await upstream.arrayBuffer())
          : null;
      if (session.employee !== employee) {
        throw new GatewayError(401, "authentication_required");
      }
      res.writeHead(upstream.status, {
        "Content-Type": contentType,
        "Content-Disposition": disposition,
      });
      if (csv) res.end(csv);
      else await pipeline(Readable.fromWeb(upstream.body), res);
    } else if (
      action === "qr-background-image" &&
      upstream.ok &&
      upstream.body
    ) {
      res.writeHead(upstream.status, {
        "Content-Type": upstream.headers.get("content-type"),
      });
      await pipeline(Readable.fromWeb(upstream.body), res);
    } else {
      res.writeHead(upstream.status, {
        "Content-Type":
          upstream.headers.get("content-type") ?? "application/json",
      });
      res.end(await upstream.text());
    }
    activity(req, action, employee, upstream.status);
  }

  async function handle(req, res) {
    res.setHeader("Cache-Control", "no-store");
    res.setHeader("X-Content-Type-Options", "nosniff");
    res.setHeader("Referrer-Policy", "same-origin");
    res.setHeader(
      "Permissions-Policy",
      "camera=(), microphone=(), geolocation=()",
    );
    res.setHeader(
      "Content-Security-Policy",
      "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'" +
        (canManage ? "; img-src 'self' data:" : ""),
    );
    if (Date.now() >= expiresAt)
      throw new GatewayError(401, "preview_required");
    if (
      !peerAllowed(req.socket.remoteAddress) ||
      "http://" + req.headers.host !== origin ||
      (req.headers.origin && req.headers.origin !== origin) ||
      (["POST", "PUT", "DELETE"].includes(req.method) &&
        req.headers.origin !== origin)
    ) {
      throw new GatewayError(403, "access_denied");
    }
    const url = new URL(req.url, origin);
    if (url.origin !== origin) throw new GatewayError(403, "access_denied");
    if (!canManage && url.pathname.startsWith("/api/v1/admin/")) {
      throw new GatewayError(404, "not_found");
    }
    const asset = assets.get(
      ["/qr-check-in", "/qr-event"].includes(url.pathname) ? "/" : url.pathname,
    );
    if (req.method === "GET" && asset) {
      res.writeHead(200, { "Content-Type": asset.mime });
      res.end(asset.content);
      return;
    }

    const session = sessionFor(req, sessions);
    if (req.method === "POST" && url.pathname === "/demo/unlock") {
      const key = await singleField(req, "key");
      const provided = Buffer.from(typeof key === "string" ? key : "");
      if (
        provided.length !== expectedKey.length ||
        !timingSafeEqual(provided, expectedKey)
      ) {
        throw new GatewayError(401, "preview_required");
      }
      if (!session) {
        if (sessions.size >= 64)
          throw new GatewayError(503, "service_unavailable");
        const id = randomBytes(24).toString("base64url");
        sessions.set(id, { employee: null });
        res.setHeader(
          "Set-Cookie",
          cookieName + "=" + id + "; Path=/; HttpOnly; SameSite=Strict",
        );
      }
      json(res, 200, { unlocked: true });
      activity(req, "open", null, 200);
      return;
    }

    const isSession = url.pathname === "/demo/session";
    let action;
    if (req.method === "GET") action = readActions.get(url.pathname);
    if (url.pathname === backgrounds && req.method === "GET")
      action = "qr-background-list";
    if (url.pathname === backgrounds && req.method === "POST")
      action = "qr-background-upload";
    if (req.method === "GET" && backgroundImage.test(url.pathname))
      action = "qr-background-image";
    if (req.method === "DELETE" && backgroundImage.test(url.pathname))
      action = "qr-background-delete";
    const eventAttendanceRead = url.pathname.match(eventAttendanceOccurrence);
    if (req.method === "GET" && eventSeriesExport.test(url.pathname))
      action = "event-series-export";
    if (req.method === "GET" && eventAttendanceRead)
      action = eventAttendanceRead[1]
        ? "event-attendance-export"
        : "event-attendance-view";
    if (req.method === "POST" && url.pathname === apiBase) action = "check-in";
    if (req.method === "POST" && url.pathname === accessLogImports)
      action = "access-log-import";
    if (
      req.method === "POST" &&
      url.pathname === "/api/v1/admin/organization-sync"
    )
      action = "organization-sync";
    if (req.method === "POST" && url.pathname === eventAttendance)
      action = "event-attendance";
    const eventQrRequest = url.pathname.match(eventQrPath);
    if (eventQrRequest) {
      const operation = eventQrRequest[1];
      if (req.method === "GET" && operation === undefined)
        action = "event-qr-status";
      if (req.method === "GET" && operation === "audit")
        action = "event-qr-audit";
      if (req.method === "POST" && operation === undefined)
        action = "event-qr-issue";
      if (req.method === "POST" && operation === "rotate")
        action = "event-qr-rotate";
    }
    if (req.method === "POST" && url.pathname === attendanceQr)
      action = "qr-issue";
    if (req.method === "POST" && url.pathname === attendanceQr + "/rotate")
      action = "qr-rotate";
    if (req.method === "POST" && eventVisibilityPath.test(url.pathname))
      action = "event-visibility";
    if (
      req.method === "POST" &&
      (url.pathname === events || eventSeriesPath.test(url.pathname))
    )
      action = "event-create";
    if (req.method === "PUT" && eventEditPath.test(url.pathname))
      action = "event-edit";
    if (
      url.pathname === attendanceQr + "/print-design" ||
      eventQrPrintPath.test(url.pathname)
    ) {
      if (req.method === "GET") action = "qr-print-design";
      if (req.method === "PUT") action = "qr-print-save";
    }
    if (
      ["PUT", "DELETE"].includes(req.method) &&
      permissionPath.test(url.pathname)
    )
      action = "permission-change";
    if (!action && !(isSession && ["GET", "POST"].includes(req.method))) {
      throw new GatewayError(404, "not_found");
    }
    if (!session) throw new GatewayError(401, "preview_required");

    if (isSession) {
      if (req.method === "POST") {
        const employee = await singleField(req, "employee");
        if (
          employee !== null &&
          (typeof employee !== "string" || !Object.hasOwn(tokens, employee))
        ) {
          throw new GatewayError(400, "invalid_request");
        }
        session.employee = employee;
        activity(
          req,
          employee === null ? "sign-out" : "sign-in",
          employee,
          200,
        );
      }
      json(res, 200, {
        employee: session.employee,
        managementEnabled: canManage,
      });
      return;
    }
    await forward(req, res, url, session, action);
  }

  const server = createServer(
    { requestTimeout: 8000, headersTimeout: 5000 },
    (req, res) => {
      void handle(req, res).catch((error) => {
        if (res.headersSent || res.destroyed) {
          res.destroy();
          return;
        }
        if (!(error instanceof GatewayError))
          console.error("The preview gateway request failed.");
        const status = error instanceof GatewayError ? error.status : 500;
        const code =
          error instanceof GatewayError ? error.message : "unexpected";
        json(res, status, { status, code }, "application/problem+json");
      });
    },
  );
  server.listen(port, host);
  await once(server, "listening");
  origin = "http://" + host + ":" + server.address().port;
  return {
    origin,
    close() {
      return new Promise((resolve) => {
        server.close(resolve);
        server.closeAllConnections();
      });
    },
  };
}
