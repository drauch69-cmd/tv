package com.streamlink.next

import com.streamlink.core.log.Area
import org.json.JSONArray
import org.json.JSONObject

/**
 * Per-build checks (StreamLink Next): a short list of things to try on the TV for this build (assets/next-checks.json),
 * answered on the phone page with Pass / Fail / Not seen. Answers belong to one build (a new build starts empty) and go
 * at the top of the report, so a "What happened?" copy carries them.
 */
object BuildChecks {
    private val ANSWERS = setOf("pass", "fail", "unseen")

    private fun items(): List<Pair<String, String>> = try {
        val a = JSONArray(Graph.app.assets.open("next-checks.json").bufferedReader().use { it.readText() })
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { it.optString("id") to it.optString("text") } }.filter { it.first.isNotEmpty() }
    } catch (_: Exception) { emptyList() }

    /** This build's answers (empty when they were given for another build). */
    private fun answers(): JSONObject {
        val o = Graph.settings.obj("build_checks") ?: return JSONObject()
        return if (o.optInt("build") == BuildConfig.VERSION_CODE) o.optJSONObject("answers") ?: JSONObject() else JSONObject()
    }

    fun answer(id: String, answer: String) {
        if (answer !in ANSWERS && answer.isNotEmpty()) return
        val item = items().firstOrNull { it.first == id } ?: return
        val a = answers()
        if (answer.isEmpty()) a.remove(id) else a.put(id, answer)
        Graph.settings.set("build_checks", JSONObject().put("build", BuildConfig.VERSION_CODE).put("answers", a))
        if (answer.isNotEmpty()) Graph.log(Area.APP, "Check ${answer.uppercase()}: ${item.second.take(80)}")
    }

    fun json(): JSONArray {
        val a = answers()
        return JSONArray().apply { items().forEach { (id, text) -> put(JSONObject().put("id", id).put("text", text).put("answer", a.optString(id))) } }
    }

    /** "Checks for this build: 3 pass, 1 fail (…), 4 not answered", or null before any answer. */
    fun summary(): String? {
        val a = answers()
        if (a.length() == 0) return null
        val list = items()
        val count = { k: String -> list.count { a.optString(it.first) == k } }
        val failed = list.filter { a.optString(it.first) == "fail" }.joinToString("; ") { it.first }
        val open = list.count { a.optString(it.first).isEmpty() }
        return "Checks for this build: ${count("pass")} pass, ${count("fail")} fail" + (if (failed.isNotEmpty()) " ($failed)" else "") +
            ", ${count("unseen")} not seen, $open not answered"
    }
}
