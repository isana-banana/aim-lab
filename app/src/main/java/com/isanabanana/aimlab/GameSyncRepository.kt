package com.isanabanana.aimlab

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Online/offline synchronization client.
 * Call sync() from the app lifecycle when connectivity is available.
 * Game code should call saveProgress() after each durable game-state change.
 */
class GameSyncRepository(context: Context) {
    companion object {
        const val API_BASE_URL = "https://pop-it-logic.bravewarrior110.workers.dev"
        private const val PREFS = "pop_it_logic_sync"
        private const val PLAYER_KEY = "player_id"
    }

    private val appContext = context.applicationContext
    private val store = OfflineGameStore(appContext)
    private val executor = Executors.newSingleThreadExecutor()
    val playerId: String = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .let { prefs ->
            prefs.getString(PLAYER_KEY, null) ?: UUID.randomUUID().toString().also {
                prefs.edit().putString(PLAYER_KEY, it).apply()
            }
        }

    fun saveProgress(levelId: String, progress: JSONObject) {
        store.saveProgress(levelId, progress, nowIso())
        // The dirty flag is durable; a later sync() retries this upload.
    }

    fun cachedLevelJson(levelId: String): String? = store.getLevelJson(levelId)
    fun cachedLevelSvg(levelId: String): String? = store.getLevelSvg(levelId)
    fun cachedProgress(levelId: String): JSONObject? = store.getProgress(levelId)
    fun cachedLevelIds(): List<String> = store.cachedLevelIds()

    internal fun loadLevel(levelId: String, onComplete: (PopLevel?, String?, String?) -> Unit) {
        executor.execute {
            try {
                val json = store.getLevelJson(levelId)
                    ?: throw IllegalStateException("Data $levelId belum tersedia di cache.")
                val svg = store.getLevelSvg(levelId).orEmpty()
                if (svg.isBlank()) throw IllegalStateException("SVG papan untuk $levelId belum tersedia.")
                onComplete(PopLevelLoader.load(JSONObject(json)), svg, null)
            } catch (error: Exception) {
                onComplete(null, null, error.message ?: "Gagal memuat level.")
            }
        }
    }

    internal fun loadFirstLevel(onComplete: (PopLevel?, String?, String?) -> Unit) {
        sync { _, syncMessage ->
            val ids = store.cachedLevelIds().sorted().take(10)
            val firstId = ids.firstOrNull()
            if (firstId == null) {
                onComplete(null, null, syncMessage.ifBlank {
                    "Belum ada level di D1 dan belum ada cache offline."
                })
            } else {
                loadLevel(firstId, onComplete)
            }
        }
    }

    fun sync(onComplete: ((Boolean, String) -> Unit)? = null) {
        executor.execute {
            try {
                val catalog = request("GET", "/api/levels")
                val levels = catalog.optJSONArray("levels")
                if (levels != null) {
                    for (i in 0 until minOf(levels.length(), 10)) {
                        val item = levels.getJSONObject(i)
                        val id = item.getString("id")
                        val updatedAt = item.optString("updated_at", "")
                        if (store.isLevelCurrent(id, updatedAt)) continue
                        val detail = request("GET", "/api/levels/$id")
                        val levelJson = detail.getJSONObject("level").toString()
                        store.cacheLevel(
                            id,
                            detail.optString("title", id),
                            levelJson,
                            detail.optString("svg", ""),
                            detail.optString("updatedAt", "")
                        )
                    }
                }

                val remote = request("GET", "/api/progress/$playerId")
                val remoteRows = remote.optJSONArray("progress")
                if (remoteRows != null) {
                    for (i in 0 until remoteRows.length()) {
                        val row = remoteRows.getJSONObject(i)
                        store.applyRemoteProgress(
                            row.getString("levelId"),
                            row.getJSONObject("progress").toString(),
                            row.optString("clientUpdatedAt", "")
                        )
                    }
                }

                var uploaded = 0
                for ((levelId, progressJson, timestamp) in store.dirtyProgress()) {
                    val body = JSONObject()
                        .put("progress", JSONObject(progressJson))
                        .put("clientUpdatedAt", timestamp)
                    val result = request("PUT", "/api/progress/$playerId/$levelId", body)
                    if (result.optBoolean("accepted")) {
                        store.markProgressSynced(levelId, timestamp)
                        uploaded++
                    }
                }
                onComplete?.invoke(true, "Sinkronisasi selesai. $uploaded progres dikirim.")
            } catch (error: Exception) {
                onComplete?.invoke(false, error.message ?: "Sinkronisasi gagal. Data offline tetap tersimpan.")
            }
        }
    }

    private fun request(method: String, path: String, body: JSONObject? = null): JSONObject {
        val connection = (URL(API_BASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Server HTTP $code: ${JSONObject(text).optString("error", text)}")
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    private fun nowIso(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }
}
