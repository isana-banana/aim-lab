CREATE TABLE IF NOT EXISTS player_progress (
  player_id TEXT NOT NULL,
  level_id TEXT NOT NULL,
  progress_json TEXT NOT NULL,
  client_updated_at TEXT NOT NULL,
  updated_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
  PRIMARY KEY (player_id, level_id)
);

CREATE INDEX IF NOT EXISTS idx_player_progress_player_updated
  ON player_progress(player_id, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_player_progress_updated
  ON player_progress(updated_at);
