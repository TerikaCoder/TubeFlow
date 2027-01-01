package com.tubeflow.app.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Fetches real YouTube search autocomplete suggestions from Google's public suggest endpoint.
 * Failures are non-fatal: local search-history suggestions are still shown by the UI.
 */
class SearchSuggestionsRepository {

    suspend fun suggest(query: String, limit: Int = 8): List<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        var connection: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(q, Charsets.UTF_8.name())
            val url = URL("https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=$encoded")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) TubeFlow")
                setRequestProperty("Accept", "application/json")
            }
            if (connection.responseCode !in 200..299) return@withContext emptyList()
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONArray(body)
            val suggestions = root.optJSONArray(1) ?: return@withContext emptyList()
            buildList {
                for (i in 0 until suggestions.length()) {
                    val text = suggestions.optString(i).trim()
                    if (text.isNotEmpty() && none { it.equals(text, ignoreCase = true) }) {
                        add(text)
                    }
                    if (size >= limit) break
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        } finally {
            connection?.disconnect()
        }
    }
}
