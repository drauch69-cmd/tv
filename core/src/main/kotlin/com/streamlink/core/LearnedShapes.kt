package com.streamlink.core

import org.json.JSONArray

/**
 * Per-site memory of what one event row looks like (a CSS selector list-extract.js reported for a real list; ported
 * from Sports). Pages of the same site that show a single event have nothing that repeats, so the extractor uses these
 * to find that one row. Only structure is stored, never page text. Next keeps them as learned facts (one per site,
 * value [encode]d). Pure.
 */
object LearnedShapes {
    const val PER_HOST = 4
    const val MAX_LEN = 300

    fun key(host: String?): String? = host?.trim()?.lowercase()?.removePrefix("www.")?.trimEnd('.')?.ifEmpty { null }

    /** Newest first, no duplicates, at most [PER_HOST]. */
    fun merge(list: List<String>, shape: String): List<String> = (listOf(shape) + list.filter { it != shape }).take(PER_HOST)

    /** A real list (2+ rows, at least half with a time or live marker, not read by a recipe) teaches its row shape. */
    fun worthKeeping(shape: String, shapeTimed: Double, rows: Int, byRecipe: Boolean): Boolean =
        shape.isNotBlank() && shape.length <= MAX_LEN && shapeTimed >= 0.5 && rows >= 2 && !byRecipe

    fun encode(list: List<String>): String = JSONArray(list).toString()

    fun decode(text: String?): List<String> = try {
        val a = JSONArray(text ?: return emptyList())
        (0 until a.length()).mapNotNull { a.optString(it).ifEmpty { null } }
    } catch (_: Exception) { emptyList() }
}
