package com.nontonin.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object FavoritesStore {
    private const val PREFS_NAME = "lk21_favorites"
    private const val KEY_ITEMS = "items"
    private const val MAX_ITEMS = 200

    @Synchronized
    fun isFavorite(context: Context, link: String): Boolean {
        if (link.isBlank()) return false
        return listInternal(context).any { it.link == link }
    }

    @Synchronized
    fun toggle(context: Context, item: MovieItem): Boolean {
        if (item.link.isBlank()) return false
        val items = listInternal(context).toMutableList()
        val idx = items.indexOfFirst { it.link == item.link }
        return if (idx >= 0) {
            items.removeAt(idx)
            persist(context, items)
            false
        } else {
            items.add(0, item)
            if (items.size > MAX_ITEMS) items.subList(MAX_ITEMS, items.size).clear()
            persist(context, items)
            true
        }
    }

    @Synchronized
    fun list(context: Context): List<MovieItem> = listInternal(context)

    @Synchronized
    fun remove(context: Context, link: String) {
        val items = listInternal(context).filterNot { it.link == link }
        persist(context, items)
    }

    private fun listInternal(context: Context): List<MovieItem> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<MovieItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val link = o.optString("link")
                val title = o.optString("title")
                if (link.isBlank() || title.isBlank()) continue
                list.add(
                    MovieItem(
                        title = title,
                        link = link,
                        thumbnail = o.optString("thumbnail").takeIf { it.isNotBlank() },
                        rating = o.optString("rating").takeIf { it.isNotBlank() },
                        year = o.optString("year").takeIf { it.isNotBlank() },
                        quality = o.optString("quality").takeIf { it.isNotBlank() },
                        duration = o.optString("duration").takeIf { it.isNotBlank() },
                        isSeries = o.optBoolean("isSeries", false)
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persist(context: Context, items: List<MovieItem>) {
        val arr = JSONArray()
        for (m in items) {
            arr.put(JSONObject().apply {
                put("title", m.title)
                put("link", m.link)
                put("thumbnail", m.thumbnail ?: "")
                put("rating", m.rating ?: "")
                put("year", m.year ?: "")
                put("quality", m.quality ?: "")
                put("duration", m.duration ?: "")
                put("isSeries", m.isSeries)
            })
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
    }
}
