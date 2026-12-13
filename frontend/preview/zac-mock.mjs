import { createServer } from "node:http";
import { once } from "node:events";

const maxBodyBytes = 1_048_576;

async function readBody(request) {
  const chunks = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > maxBodyBytes) throw new Error("request_too_large");
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString("utf8"));
}

function writeJson(response, status, value) {
  response.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
  });
  response.end(JSON.stringify(value));
}

export async function startLocalMockZac(onImport) {
  const contract = "attendance-sync-demo/v1";
  let requestCount = 0;
  const server = createServer(async (request, response) => {
    if (
      request.method !== "POST" ||
      request.url !== "/mock/attendance-batches"
    ) {
      writeJson(response, 404, { error: "not_found" });
      return;
    }

    try {
      const body = await readBody(request);
      const entries = body?.entries;
      if (
        body?.contract !== contract ||
        body?.batchKind !== "FICTIONAL_OFFICE_CHECK_INS" ||
        !Array.isArray(entries) ||
        entries.length === 0 ||
        entries.length > 5000 ||
        entries.some(
          (row) =>
            !/^DEMO-[0-9]{3}$/.test(row?.employeeCode ?? "") ||
            row?.entryKind !== "OFFICE_CHECK_IN" ||
            !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?\+09:00$/.test(
              row?.checkedAtJst ?? "",
            ) ||
            !Number.isFinite(Date.parse(row?.checkedAtJst ?? "")),
        )
      ) {
        writeJson(response, 400, { error: "invalid_fictional_payload" });
        return;
      }

      requestCount++;
      onImport({ requestCount, entries });
      const results = entries.map((entry, index) => ({
        index,
        employeeCode: entry.employeeCode,
        outcome: "accepted",
      }));
      writeJson(response, 200, {
        contract,
        recordCount: results.length,
        acceptedCount: results.length,
        alreadyPresentCount: 0,
        rejectedCount: 0,
        entries: results,
      });
    } catch (error) {
      writeJson(response, error.message === "request_too_large" ? 413 : 400, {
        error: "invalid_fictional_request",
      });
    }
  });

  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  const address = server.address();
  if (!address || typeof address === "string")
    throw new Error("The local mock ZAC did not bind to an IPv4 port.");

  return {
    baseUrl: `http://127.0.0.1:${address.port}/`,
    requestCount: () => requestCount,
    close: async () => {
      server.close();
      server.closeAllConnections();
      await once(server, "close");
    },
  };
}
