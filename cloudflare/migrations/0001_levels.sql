CREATE TABLE IF NOT EXISTS levels (
  id TEXT PRIMARY KEY NOT NULL,
  title TEXT NOT NULL,
  level_json TEXT NOT NULL,
  svg_text TEXT NOT NULL,
  script_text TEXT NOT NULL DEFAULT '',
  updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);

CREATE INDEX IF NOT EXISTS idx_levels_updated_at ON levels(updated_at DESC);
