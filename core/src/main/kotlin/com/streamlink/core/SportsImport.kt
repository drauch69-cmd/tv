package com.streamlink.core

/**
 * Bringing the user's lists over from a StreamLink Sports settings backup (a zip whose shared_prefs/streamlink.xml
 * holds them as JSON under "lists"). Pure: the caller unzips; this reads the XML text and merges. Never throws.
 */
object SportsImport {
    const val PREFS_ENTRY = "shared_prefs/streamlink.xml"

    /** The lists saved in Sports' settings file, or empty when there are none or the file is not one. */
    fun lists(prefsXml: String): List<SavedList> {
        val m = Regex("""<string\s+name="lists"\s*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).find(prefsXml) ?: return emptyList()
        return SavedListsJson.parse(unescape(m.groupValues[1]))
    }

    data class Merged(val lists: List<SavedList>, val added: Int, val skipped: Int)

    /**
     * Adds [incoming] after [existing]. A list whose address is already saved is skipped (the user's Next copy wins);
     * ids that clash get a new one. Ranks come along and are made tidy ([Ranking.normalize]).
     */
    fun merge(existing: List<SavedList>, incoming: List<SavedList>, newId: () -> String): Merged {
        val urls = existing.map { norm(it.url) }.toHashSet()
        val ids = existing.map { it.id }.toHashSet()
        val out = existing.toMutableList()
        var added = 0
        var skipped = 0
        for (l in incoming) {
            if (!urls.add(norm(l.url))) { skipped++; continue }
            var id = l.id
            while (id.isEmpty() || !ids.add(id)) id = newId()
            out += l.copy(id = id)
            added++
        }
        return Merged(Ranking.normalize(out), added, skipped)
    }

    private fun norm(url: String) = url.trim().removeSuffix("/").lowercase()

    /** XML text escapes as Android writes them. */
    fun unescape(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val end = s.indexOf(';', i)
                if (end > i) {
                    val ent = s.substring(i + 1, end)
                    val rep = when {
                        ent == "quot" -> "\""
                        ent == "amp" -> "&"
                        ent == "lt" -> "<"
                        ent == "gt" -> ">"
                        ent == "apos" -> "'"
                        ent.startsWith("#x") -> ent.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                        ent.startsWith("#") -> ent.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                        else -> null
                    }
                    if (rep != null) { sb.append(rep); i = end + 1; continue }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }
}
