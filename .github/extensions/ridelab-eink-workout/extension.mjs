import http from "node:http";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { createCanvas, joinSession, CanvasError } from "@github/copilot-sdk/extension";

const here = path.dirname(fileURLToPath(import.meta.url));
const declaration = JSON.parse(await readFile(path.join(here, "extension.json"), "utf8"));
const servers = new Map();
const selections = new Map();

const actionHandlers = {
  select_scheme: async ({ instanceId, input }) => {
    if (!input?.scheme || !["a", "b"].includes(input.scheme)) {
      throw new CanvasError("INVALID_SCHEME", "Scheme must be a or b.");
    }
    selections.set(instanceId, input.scheme);
    return { scheme: input.scheme };
  },
};

const canvases = declaration.canvases.map((canvas) =>
  createCanvas({
    ...canvas,
    actions: canvas.actions?.map((action) => ({
      ...action,
      handler: actionHandlers[action.name],
    })),
    open: async ({ instanceId }) => {
      if (servers.has(instanceId)) {
        return servers.get(instanceId).url;
      }
      const htmlPath = path.join(here, "index.html");
      const server = http.createServer(async (request, response) => {
        try {
          const url = new URL(request.url ?? "/", "http://127.0.0.1");
          if (url.pathname === "/") {
            response.writeHead(200, { "content-type": "text/html; charset=utf-8" });
            response.end(await readFile(htmlPath));
            return;
          }
          if (url.pathname === "/state") {
            response.writeHead(200, { "content-type": "application/json" });
            response.end(JSON.stringify({ scheme: selections.get(instanceId) ?? "a" }));
            return;
          }
          const allowed = new Set(["scheme-a.svg", "scheme-b.svg", "comparison.svg"]);
          if (url.pathname.startsWith("/artifacts/")) {
            const name = path.basename(url.pathname);
            if (!allowed.has(name)) {
              response.writeHead(404).end();
              return;
            }
            response.writeHead(200, { "content-type": "image/svg+xml" });
            response.end(await readFile(path.join(here, "artifacts", name)));
            return;
          }
          response.writeHead(404).end();
        } catch (error) {
          response.writeHead(500, { "content-type": "text/plain" });
          response.end(error instanceof Error ? error.message : "Internal server error");
        }
      });
      await new Promise((resolve, reject) => {
        server.once("error", reject);
        server.listen(0, "127.0.0.1", resolve);
      });
      const address = server.address();
      if (!address || typeof address === "string") {
        throw new CanvasError("SERVER_START_FAILED", "Could not start the preview server.");
      }
      const entry = { server, url: `http://127.0.0.1:${address.port}/` };
      servers.set(instanceId, entry);
      return entry.url;
    },
    onClose: async ({ instanceId }) => {
      const entry = servers.get(instanceId);
      if (entry) {
        entry.server.close();
        servers.delete(instanceId);
      }
    },
  }),
);

await joinSession({ canvases });
