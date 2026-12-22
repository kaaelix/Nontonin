package com.nontonin.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class WatchRecord(
    val mediaLink: String,
    val title: String,
    val thumbnail: String,
    val isSeries: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val season: String,
    val episodeNo: Int,
    val episodeTitle: String,
    val episodeUrl: String,
    val serverIndex: Int,
    val updatedAt: Long
)

object WatchHistoryStore {
    private const val PREFS_NAME = "lk21_watch_history"
    private const val KEY_RECORDS = "records"
    private const val MAX_RECORDS = 50

    @Synchronized
    fun save(context: Context, record: WatchRecord) {
        if (record.mediaLink.isBlank()) return
        val items = listInternal(context).filterNot { it.mediaLink == record.mediaLink }.toMutableList()
        items.add(0, record)
        if (items.size > MAX_RECORDS) {
            items.subList(MAX_RECORDS, items.size).clear()
        }
        persist(context, items)
    }

    @Synchronized
    fun updateProgress(context: Context, mediaLink: String, positionMs: Long, durationMs: Long) {
        if (mediaLink.isBlank()) return
        val items = listInternal(context).toMutableList()
        val idx = items.indexOfFirst { it.mediaLink == mediaLink }
        if (idx < 0) return
        val cur = items[idx]
        val finalPos = if (durationMs > 30_000L && positionMs >= durationMs - 15_000L) 0L else positionMs.coerceAtLeast(0L)
        items[idx] = cur.copy(
            positionMs = finalPos,
            durationMs = durationMs.coerceAtLeast(cur.durationMs),
            updatedAt = System.currentTimeMillis()
        )
        items.sortByDescending { it.updatedAt }
        persist(context, items)
    }

    @Synchronized
    fun get(context: Context, mediaLink: String): WatchRecord? {
        if (mediaLink.isBlank()) return null
        return listInternal(context).firstOrNull { it.mediaLink == mediaLink }
    }

    @Synchronized
    fun list(context: Context): List<WatchRecord> = listInternal(context)

    @Synchronized
    fun remove(context: Context, mediaLink: String) {
        val items = listInternal(context).filterNot { it.mediaLink == mediaLink }
        persist(context, items)
    }

    @Synchronized
    fun clear(context: Context) {
        persist(context, emptyList())
    }

    fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    private fun listInternal(context: Context): List<WatchRecord> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RECORDS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<WatchRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val link = o.optString("mediaLink")
                if (link.isBlank()) continue
                list.add(
                    WatchRecord(
                        mediaLink = link,
                        title = o.optString("title"),
                        thumbnail = o.optString("thumbnail"),
                        isSeries = o.optBoolean("isSeries", false),
                        positionMs = o.optLong("positionMs", 0L),
                        durationMs = o.optLong("durationMs", 0L),
                        season = o.optString("season"),
                        episodeNo = o.optInt("episodeNo", 0),
                        episodeTitle = o.optString("episodeTitle"),
                        episodeUrl = o.optString("episodeUrl"),
                        serverIndex = o.optInt("serverIndex", 0),
                        updatedAt = o.optLong("updatedAt", 0L)
                    )
                )
            }
            list.sortByDescending { it.updatedAt }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persist(context: Context, items: List<WatchRecord>) {
        val arr = JSONArray()
        for (r in items) {
            arr.put(JSONObject().apply {
                put("mediaLink", r.mediaLink)
                put("title", r.title)
                put("thumbnail", r.thumbnail)
                put("isSeries", r.isSeries)
                put("positionMs", r.positionMs)
                put("durationMs", r.durationMs)
                put("season", r.season)
                put("episodeNo", r.episodeNo)
                put("episodeTitle", r.episodeTitle)
                put("episodeUrl", r.episodeUrl)
                put("serverIndex", r.serverIndex)
                put("updatedAt", r.updatedAt)
            })
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECORDS, arr.toString())
            .apply()
    }
}
