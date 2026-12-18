package com.isanabanana.aimlab

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/**
 * Durable offline cache for downloaded levels and player progress.
 * Progress is written locally first; sync can be retried whenever connectivity returns.
 */
class OfflineGameStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "pop_it_logic_offline.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE cached_levels (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                level_json TEXT NOT NULL,
                svg_text TEXT NOT NULL DEFAULT '',
                server_updated_at TEXT NOT NULL DEFAULT ''
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE player_progress (
                level_id TEXT PRIMARY KEY NOT NULL,
                progress_json TEXT NOT NULL,
                client_updated_at TEXT NOT NULL,
                dirty INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE progress_summaries (
                level_id TEXT PRIMARY KEY NOT NULL,
                progress_json TEXT NOT NULL,
                client_updated_at TEXT NOT NULL,
                dirty INTEGER NOT NULL DEFAULT 1
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS progress_summaries (
                    level_id TEXT PRIMARY KEY NOT NULL,
                    progress_json TEXT NOT NULL,
                    client_updated_at TEXT NOT NULL,
                    dirty INTEGER NOT NULL DEFAULT 1
                )
            """.trimIndent())
            db.execSQL("""
                INSERT OR REPLACE INTO progress_summaries(level_id, progress_json, client_updated_at, dirty)
                SELECT level_id,
                    json_object('moves', json_extract(progress_json, '$.moves'),
                                'elapsedMs', json_extract(progress_json, '$.elapsedMs'),
                                'solved', json_extract(progress_json, '$.solved')),
                    client_updated_at, 1
                FROM player_progress
            """.trimIndent())
        }
    }

    fun cacheLevel(id: String, title: String, levelJson: String, svg: String, updatedAt: String) {
        val values = ContentValues().apply {
            put("id", id)
            put("title", title)
            put("level_json", levelJson)
            put("svg_text", svg)
            put("server_updated_at", updatedAt)
        }
        writableDatabase.insertWithOnConflict("cached_levels", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getLevelJson(id: String): String? = readableDatabase.rawQuery(
        "SELECT level_json FROM cached_levels WHERE id = ?", arrayOf(id)
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    fun getLevelSvg(id: String): String? = readableDatabase.rawQuery(
        "SELECT svg_text FROM cached_levels WHERE id = ?", arrayOf(id)
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    fun isLevelCurrent(id: String, serverUpdatedAt: String): Boolean =
        readableDatabase.rawQuery(
            "SELECT server_updated_at FROM cached_levels WHERE id = ?", arrayOf(id)
        ).use { cursor -> cursor.moveToFirst() && cursor.getString(0) == serverUpdatedAt }

    fun cachedLevelIds(): List<String> = readableDatabase.rawQuery(
        "SELECT id FROM cached_levels ORDER BY id", null
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    /** Full resumable snapshot stays local; only the most recently played level is retained. */
    fun saveProgress(levelId: String, progress: JSONObject, timestamp: String = java.time.Instant.now().toString()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val snapshot = ContentValues().apply {
                put("level_id", levelId); put("progress_json", progress.toString())
                put("client_updated_at", timestamp); put("dirty", 0)
            }
            db.delete("player_progress", "level_id != ?", arrayOf(levelId))
            db.insertWithOnConflict("player_progress", null, snapshot, SQLiteDatabase.CONFLICT_REPLACE)
            val summary = JSONObject()
                .put("moves", progress.optInt("moves", 0))
                .put("elapsedMs", progress.optLong("elapsedMs", 0L))
                .put("solved", progress.optBoolean("solved", false))
            val summaryValues = ContentValues().apply {
                put("level_id", levelId); put("progress_json", summary.toString())
                put("client_updated_at", timestamp); put("dirty", 1)
            }
            db.insertWithOnConflict("progress_summaries", null, summaryValues, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun getProgress(levelId: String): JSONObject? = readableDatabase.rawQuery(
        "SELECT progress_json FROM player_progress WHERE level_id = ?", arrayOf(levelId)
    ).use { cursor -> if (cursor.moveToFirst()) JSONObject(cursor.getString(0)) else null }

    fun dirtyProgress(): List<Triple<String, String, String>> =
        readableDatabase.rawQuery(
            "SELECT level_id, progress_json, client_updated_at FROM progress_summaries WHERE dirty = 1 ORDER BY client_updated_at",
            null
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2))) }
        }

    /** Remote summaries never overwrite the local resumable snapshot. */
    fun applyRemoteProgress(levelId: String, progressJson: String, timestamp: String) {
        val existing = readableDatabase.rawQuery(
            "SELECT dirty, client_updated_at FROM progress_summaries WHERE level_id = ?", arrayOf(levelId)
        ).use { cursor -> if (cursor.moveToFirst()) Pair(cursor.getInt(0) != 0, cursor.getString(1)) else null }
        if (existing?.first == true || (existing != null && existing.second >= timestamp)) return
        val values = ContentValues().apply {
            put("level_id", levelId); put("progress_json", progressJson)
            put("client_updated_at", timestamp); put("dirty", 0)
        }
        writableDatabase.insertWithOnConflict("progress_summaries", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun markProgressSynced(levelId: String, timestamp: String) {
        writableDatabase.execSQL(
            "UPDATE progress_summaries SET dirty = 0 WHERE level_id = ? AND client_updated_at = ?",
            arrayOf(levelId, timestamp)
        )
    }
}
