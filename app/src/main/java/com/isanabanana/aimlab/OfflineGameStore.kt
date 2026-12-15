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
    SQLiteOpenHelper(context.applicationContext, "pop_it_logic_offline.db", null, 1) {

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
                dirty INTEGER NOT NULL DEFAULT 1
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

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

    fun saveProgress(levelId: String, progress: JSONObject, timestamp: String = java.time.Instant.now().toString()) {
        val values = ContentValues().apply {
            put("level_id", levelId)
            put("progress_json", progress.toString())
            put("client_updated_at", timestamp)
            put("dirty", 1)
        }
        writableDatabase.insertWithOnConflict("player_progress", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getProgress(levelId: String): JSONObject? = readableDatabase.rawQuery(
        "SELECT progress_json FROM player_progress WHERE level_id = ?", arrayOf(levelId)
    ).use { cursor ->
        if (cursor.moveToFirst()) JSONObject(cursor.getString(0)) else null
    }

    fun dirtyProgress(): List<Triple<String, String, String>> =
        readableDatabase.rawQuery(
            "SELECT level_id, progress_json, client_updated_at FROM player_progress WHERE dirty = 1 ORDER BY client_updated_at",
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2)))
                }
            }
        }

    fun applyRemoteProgress(levelId: String, progressJson: String, timestamp: String) {
        val existing = readableDatabase.rawQuery(
            "SELECT dirty, client_updated_at FROM player_progress WHERE level_id = ?",
            arrayOf(levelId)
        ).use { cursor ->
            if (cursor.moveToFirst()) Pair(cursor.getInt(0) != 0, cursor.getString(1)) else null
        }
        if (existing?.first == true) return
        if (existing != null && existing.second >= timestamp) return
        val values = ContentValues().apply {
            put("level_id", levelId)
            put("progress_json", progressJson)
            put("client_updated_at", timestamp)
            put("dirty", 0)
        }
        writableDatabase.insertWithOnConflict("player_progress", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun markProgressSynced(levelId: String, timestamp: String) {
        writableDatabase.execSQL(
            "UPDATE player_progress SET dirty = 0 WHERE level_id = ? AND client_updated_at = ?",
            arrayOf(levelId, timestamp)
        )
    }
}
