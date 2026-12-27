package com.prism.browser

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal data class SavedPage(
    val title: String,
    val url: String,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * JSON-backed bookmark store with URL deduplication and stable ordering.
 * Automatically migrates legacy "title|url" StringSet bookmarks if present.
 */
internal class BookmarksStore(private val prefs: SharedPreferences) {
    private val key = "bookmarks_json"
    private val legacyKey = "bookmarks"

    fun list(): List<SavedPage> {
        migrateIfNeeded()
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val url = obj.optString("url")
                    if (url.isNotBlank()) {
                        add(
                            SavedPage(
                                title = obj.optString("title").ifBlank { url },
                                url = url,
                                timestamp = obj.optLong("ts", 0L)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun contains(url: String): Boolean {
        val norm = normalize(url)
        return list().any { normalize(it.url) == norm }
    }

    fun toggle(title: String, url: String): Boolean {
        val items = list().toMutableList()
        val norm = normalize(url)
        val existingIdx = items.indexOfFirst { normalize(it.url) == norm }
        val added: Boolean
        if (existingIdx >= 0) {
            items.removeAt(existingIdx)
            added = false
        } else {
            items.add(0, SavedPage(title.ifBlank { url }, url))
            added = true
        }
        save(items)
        return added
    }

    fun remove(url: String) {
        val norm = normalize(url)
        save(list().filterNot { normalize(it.url) == norm })
    }

    private fun save(items: List<SavedPage>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject()
                    .put("title", it.title)
                    .put("url", it.url)
                    .put("ts", it.timestamp)
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun migrateIfNeeded() {
        if (prefs.contains(key)) return
        val legacy = prefs.getStringSet(legacyKey, null) ?: return
        val migrated = legacy.mapNotNull { entry ->
            val sep = entry.lastIndexOf('|')
            if (sep <= 0 || sep >= entry.lastIndex) null
            else SavedPage(entry.substring(0, sep), entry.substring(sep + 1))
        }
        save(migrated)
        prefs.edit().remove(legacyKey).apply()
    }

    private fun normalize(url: String): String = url.trim().trimEnd('/').lowercase()
}

/** Keeps the 60 most recently visited pages in JSON SharedPreferences. */
internal class HistoryStore(private val prefs: SharedPreferences) {
    private val key = "history_json"
    private val maxItems = 60

    fun list(): List<SavedPage> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val url = obj.optString("url")
                    if (url.isNotBlank()) {
                        add(
                            SavedPage(
                                title = obj.optString("title").ifBlank { url },
                                url = url,
                                timestamp = obj.optLong("ts", 0L)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun record(title: String, url: String) {
        if (url.isBlank() || url.startsWith("https://prism.local/")) return
        val items = list().filterNot { it.url == url }.toMutableList()
        items.add(0, SavedPage(title.ifBlank { url }, url))
        val trimmed = items.take(maxItems)
        save(trimmed)
    }

    fun remove(url: String) {
        save(list().filterNot { it.url == url })
    }

    fun clear() {
        prefs.edit().remove(key).apply()
    }

    private fun save(items: List<SavedPage>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject()
                    .put("title", it.title)
                    .put("url", it.url)
                    .put("ts", it.timestamp)
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
