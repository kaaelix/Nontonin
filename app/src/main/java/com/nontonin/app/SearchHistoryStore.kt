package com.nontonin.app

import android.content.Context
import org.json.JSONArray

object SearchHistoryStore {
    private const val PREFS_NAME = "lk21_search_history"
    private const val KEY_QUERIES = "queries"
    private const val MAX_QUERIES = 15

    @Synchronized
    fun add(context: Context, query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val items = listInternal(context).filterNot { it.equals(q, ignoreCase = true) }.toMutableList()
        items.add(0, q)
        if (items.size > MAX_QUERIES) items.subList(MAX_QUERIES, items.size).clear()
        persist(context, items)
    }

    @Synchronized
    fun list(context: Context): List<String> = listInternal(context)

    @Synchronized
    fun remove(context: Context, query: String) {
        val items = listInternal(context).filterNot { it.equals(query, ignoreCase = true) }
        persist(context, items)
    }

    @Synchronized
    fun clear(context: Context) {
        persist(context, emptyList())
    }

    private fun listInternal(context: Context): List<String> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_QUERIES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotEmpty()) list.add(s)
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persist(context: Context, items: List<String>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_QUERIES, arr.toString())
            .apply()
    }
}
