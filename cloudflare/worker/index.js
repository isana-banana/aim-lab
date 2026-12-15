const JSON_HEADERS = { "content-type": "application/json; charset=utf-8" };
const MAX_TEXT_SIZE = 900_000;
const MAX_PROGRESS_SIZE = 64_000;
const MAX_PROGRESS_LEVELS = 500;

function response(data, status = 200, headers = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...JSON_HEADERS, ...headers },
  });
}

function corsHeaders(request, env) {
  const origin = request.headers.get("Origin") || "";
  const requestOrigin = new URL(request.url).origin;
  const configured = env.EDITOR_ORIGIN || "";
  const allowedOrigin = origin && (origin === requestOrigin || origin === configured)
    ? origin
    : "";
  const headers = {
    "access-control-allow-methods": "GET, POST, PUT, DELETE, OPTIONS",
    "access-control-allow-headers": "content-type, authorization",
    "access-control-max-age": "86400",
    "vary": "Origin",
  };
  if (allowedOrigin) headers["access-control-allow-origin"] = allowedOrigin;
  return headers;
}

function authorized(request, env) {
  const secret = env.EDITOR_API_TOKEN;
  if (!secret) return false;
  return request.headers.get("Authorization") === `Bearer ${secret}`;
}

function validId(value) {
  return typeof value === "string" && /^[a-zA-Z0-9_-]{1,64}$/.test(value);
}

function validatePayload(body) {
  if (!body || typeof body !== "object") return "Body JSON tidak valid.";
  const { id, title, level, svg, script = "" } = body;
  if (!validId(id)) return "ID level hanya boleh berisi huruf, angka, _ dan - (maksimal 64 karakter).";
  if (typeof title !== "string" || !title.trim() || title.length > 120) return "Nama level wajib diisi (maksimal 120 karakter).";
  if (!level || typeof level !== "object" || level.id !== id) return "Data level harus berupa object dan ID-nya harus sama.";
  if (!Array.isArray(level.bubbles) || level.bubbles.length > 500) return "Level harus memakai format bubbles manual (maksimal 500 gelembung).";
  if (typeof svg !== "string" || !svg.trim() || !svg.includes("<svg")) return "SVG papan tidak ditemukan.";
  if (typeof script !== "string") return "Script harus berupa teks.";
  if (JSON.stringify(body).length > MAX_TEXT_SIZE) return "Ukuran data level terlalu besar (maksimal sekitar 900 KB).";
  for (const bubble of level.bubbles) {
    if (!bubble || typeof bubble.id !== "string" ||
        !Number.isFinite(bubble.x) || !Number.isFinite(bubble.y) ||
        !Number.isFinite(bubble.radius) || bubble.radius <= 0 ||
        !["normal", "neighbor", "chain", "obstacle"].includes(bubble.type || "normal")) {
      return "Ada data gelembung yang tidak valid.";
    }
    if (bubble.x < -0.5 || bubble.x > 0.5 || bubble.y < -0.5 || bubble.y > 0.5) {
      return "Posisi gelembung harus berada di dalam papan (-0.5 sampai 0.5).";
    }
  }
  return null;
}

function validPlayerId(value) {
  return typeof value === "string" && /^[a-f0-9-]{36}$/i.test(value);
}

function validTimestamp(value) {
  return typeof value === "string" && value.length <= 40 && !Number.isNaN(Date.parse(value));
}

export default {
  async fetch(request, env) {
    const cors = corsHeaders(request, env);
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: cors });
    const url = new URL(request.url);
    const parts = url.pathname.split("/").filter(Boolean);
    if (parts[0] !== "api") return env.ASSETS.fetch(request);

    try {
      if (parts[1] === "levels") {
        if (request.method === "GET" && parts.length === 2) {
          const { results = [] } = await env.DB.prepare(
            "SELECT id, title, updated_at FROM levels ORDER BY updated_at DESC, id ASC"
          ).all();
          return response({ levels: results }, 200, cors);
        }

        if (request.method === "GET" && parts.length === 3) {
          const row = await env.DB.prepare(
            "SELECT id, title, level_json, svg_text, script_text, updated_at FROM levels WHERE id = ?"
          ).bind(parts[2]).first();
          if (!row) return response({ error: "Level tidak ditemukan." }, 404, cors);
          return response({
            id: row.id,
            title: row.title,
            level: JSON.parse(row.level_json),
            svg: row.svg_text,
            script: row.script_text,
            updatedAt: row.updated_at,
          }, 200, cors);
        }

        if (request.method === "POST" || request.method === "PUT") {
          if (!authorized(request, env)) return response({ error: "Token editor tidak valid atau belum dikonfigurasi." }, 401, cors);
          const body = await request.json();
          const problem = validatePayload(body);
          if (problem) return response({ error: problem }, 400, cors);
          if (request.method === "PUT" && parts.length !== 3) return response({ error: "ID level pada URL diperlukan." }, 400, cors);
          if (request.method === "PUT" && parts[2] !== body.id) return response({ error: "ID URL dan data level berbeda." }, 400, cors);
          const sql = `INSERT INTO levels (id, title, level_json, svg_text, script_text, updated_at)
            VALUES (?, ?, ?, ?, ?, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
            ON CONFLICT(id) DO UPDATE SET title=excluded.title, level_json=excluded.level_json,
            svg_text=excluded.svg_text, script_text=excluded.script_text, updated_at=excluded.updated_at`;
          await env.DB.prepare(sql).bind(body.id, body.title.trim(), JSON.stringify(body.level), body.svg, body.script).run();
          return response({ ok: true, id: body.id }, 200, cors);
        }

        if (request.method === "DELETE" && parts.length === 3) {
          if (!authorized(request, env)) return response({ error: "Token editor tidak valid atau belum dikonfigurasi." }, 401, cors);
          const result = await env.DB.prepare("DELETE FROM levels WHERE id = ?").bind(parts[2]).run();
          return response({ ok: true, deleted: result.meta.changes > 0 }, 200, cors);
        }
        return response({ error: "Method not allowed" }, 405, cors);
      }

      // Player IDs are random UUIDs generated and stored by the game on-device.
      // Progress is isolated by (player_id, level_id); it never modifies level definitions.
      if (parts[1] === "progress") {
        const playerId = parts[2];
        if (!validPlayerId(playerId)) return response({ error: "Player ID harus berupa UUID." }, 400, cors);

        if (request.method === "GET" && parts.length === 3) {
          const { results = [] } = await env.DB.prepare(
            "SELECT level_id, progress_json, client_updated_at, updated_at FROM player_progress WHERE player_id = ? ORDER BY updated_at DESC LIMIT ?"
          ).bind(playerId, MAX_PROGRESS_LEVELS).all();
          return response({
            playerId,
            progress: results.map(row => ({
              levelId: row.level_id,
              progress: JSON.parse(row.progress_json),
              clientUpdatedAt: row.client_updated_at,
              updatedAt: row.updated_at,
            })),
          }, 200, cors);
        }

        if (request.method === "PUT" && parts.length === 4) {
          const levelId = parts[3];
          if (!validId(levelId)) return response({ error: "Level ID tidak valid." }, 400, cors);
          const body = await request.json();
          if (!body || typeof body !== "object" || !body.progress || typeof body.progress !== "object") {
            return response({ error: "Data progress tidak valid." }, 400, cors);
          }
          // Cloud stores a compact per-level summary only; board state stays on-device.
          const summary = {
            moves: Math.max(0, Math.floor(Number(body.progress.moves) || 0)),
            elapsedMs: Math.max(0, Math.floor(Number(body.progress.elapsedMs) || 0)),
            solved: body.progress.solved === true,
          };
          const clientUpdatedAt = body.clientUpdatedAt || new Date().toISOString();
          if (!validTimestamp(clientUpdatedAt)) return response({ error: "clientUpdatedAt harus berupa tanggal ISO yang valid." }, 400, cors);
          const levelExists = await env.DB.prepare("SELECT id FROM levels WHERE id = ?").bind(levelId).first();
          if (!levelExists) return response({ error: "Level tidak ditemukan." }, 404, cors);

          await env.DB.prepare(`INSERT INTO player_progress
              (player_id, level_id, progress_json, client_updated_at, updated_at)
            VALUES (?, ?, ?, ?, strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
            ON CONFLICT(player_id, level_id) DO UPDATE SET
              progress_json = excluded.progress_json,
              client_updated_at = excluded.client_updated_at,
              updated_at = excluded.updated_at
            WHERE excluded.client_updated_at >= player_progress.client_updated_at`)
            .bind(playerId, levelId, JSON.stringify(summary), clientUpdatedAt).run();

          const saved = await env.DB.prepare(
            "SELECT client_updated_at, updated_at FROM player_progress WHERE player_id = ? AND level_id = ?"
          ).bind(playerId, levelId).first();
          return response({
            ok: true,
            playerId,
            levelId,
            accepted: saved?.client_updated_at === clientUpdatedAt,
            clientUpdatedAt: saved?.client_updated_at,
            updatedAt: saved?.updated_at,
          }, 200, cors);
        }
        return response({ error: "Progress route not found." }, 404, cors);
      }

      return response({ error: "Not found" }, 404, cors);
    } catch (error) {
      return response({ error: error instanceof Error ? error.message : "Internal error" }, 500, cors);
    }
  },
};
