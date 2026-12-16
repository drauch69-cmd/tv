package com.streamlink.next

import com.streamlink.core.PlayHistory
import com.streamlink.core.SiteKey
import com.streamlink.core.SiteScores
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What the phone's Diagnostics tab shows, kept on the box: the reports of the last plays ([PlayHistory]), the site
 * scorecard ([SiteScores]), recent crashes and exits, and the samples saved by themselves when nothing was found.
 * Everything here is written only when a play ends or the app starts, never while video plays, and is size-capped.
 */
object Diagnostics {
    private val lock = Any()
    private fun historyFile() = File(Graph.app.filesDir, "report-history.json")
    private fun sampleDir() = File(Graph.app.filesDir, "fail-samples").apply { mkdirs() }

    const val MAX_EXITS = 10
    const val KEEP_SAMPLES = 3

    /** The site a page belongs to, as ranks use it: the site's name without its ending, or the host. */
    fun siteOf(url: String): String? {
        val host = SiteKey.ofUrl(url) ?: return null
        val n = SiteKey.name(host)
        return if (n != null && n.length >= SiteKey.MIN_NAME) n else host
    }

    // ---- report history ----

    /** Saves the current report as the play that started at [at] (saving the same play again replaces it). */
    fun keepReport(at: Long, title: String, outcome: String) {
        val text = try { Graph.report() } catch (_: Throwable) { return }
        Net.executor.execute {
            try {
                synchronized(lock) {
                    val f = historyFile()
                    val old = if (f.exists()) f.readText() else "[]"
                    f.writeText(PlayHistory.add(old, PlayHistory.Entry(at, title, outcome, text)))
                }
            } catch (_: Throwable) {}
        }
    }

    fun history(): List<PlayHistory.Entry> = try {
        synchronized(lock) { historyFile().takeIf { it.exists() }?.readText() }?.let { PlayHistory.list(it) } ?: emptyList()
    } catch (_: Throwable) { emptyList() }

    // ---- site scorecard ----

    /** One play on [pageUrl]'s site: the picture after [pictureMs], or null when nothing played. */
    fun score(pageUrl: String, at: Long, pictureMs: Long?) {
        val site = siteOf(pageUrl) ?: return
        synchronized(lock) { Graph.settings.set("site_scores", SiteScores.record(Graph.settings.string("site_scores", "{}"), site, at, pictureMs)) }
    }

    fun scores(): List<SiteScores.Row> = SiteScores.rows(Graph.settings.string("site_scores", "{}"))

    // ---- crashes and exits ----

    /** A crash or bad exit line (also pinned at the top of the next report), kept for the Diagnostics tab. */
    fun addExit(at: Long, text: String) {
        synchronized(lock) {
            val old = try { JSONArray(Graph.settings.string("exits", "[]")) } catch (_: Exception) { JSONArray() }
            val a = JSONArray().put(JSONObject().put("at", at).put("text", text.take(2_000)))
            for (i in 0 until minOf(old.length(), MAX_EXITS - 1)) old.optJSONObject(i)?.let { a.put(it) }
            Graph.settings.set("exits", a.toString())
        }
    }

    fun exits(): JSONArray = try { JSONArray(Graph.settings.string("exits", "[]")) } catch (_: Exception) { JSONArray() }

    // ---- samples saved by themselves when nothing was found ----

    /** Saves a sample zip of this failed play (newest [KEEP_SAMPLES] kept). Does nothing when nothing was recorded. */
    fun keepFailSample() {
        val report = try { Graph.report() } catch (_: Throwable) { return }
        val now = System.currentTimeMillis()
        Net.executor.execute {
            try {
                val zip = SampleRecorder.zip(report, BuildConfig.VERSION_NAME, now) ?: return@execute
                synchronized(lock) {
                    File(sampleDir(), SampleRecorder.fileName(now)).writeBytes(zip)
                    samples().drop(KEEP_SAMPLES).forEach { it.delete() }
                }
            } catch (_: Throwable) {}
        }
    }

    /** The saved failure samples, newest first. */
    fun samples(): List<File> = (sampleDir().listFiles { f -> f.name.endsWith(".zip") } ?: emptyArray()).sortedByDescending { it.name }

    /** A saved sample by its file name (only names this app wrote), or null. */
    fun sample(name: String): File? = samples().firstOrNull { it.name == name }
}
