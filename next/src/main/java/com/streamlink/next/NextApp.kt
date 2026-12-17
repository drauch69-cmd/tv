package com.streamlink.next

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.webkit.WebView
import com.streamlink.core.CrashText
import com.streamlink.core.Timing
import com.streamlink.core.log.Area
import com.streamlink.core.log.EventLog
import com.streamlink.core.log.ReportText
import com.streamlink.core.store.FactKind
import com.streamlink.core.store.FactStore
import com.streamlink.core.store.Settings
import com.streamlink.core.store.TextSlot
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

/**
 * The app's one owner of shared things (StreamLink Next): the event log, the settings document, the learned-facts
 * store and the app state. Screens and services reach them only through here; there are no other singletons.
 */
object Graph {
    lateinit var app: Context
        private set

    val log = EventLog()
    lateinit var settings: Settings
        private set
    lateinit var facts: FactStore
        private set

    /** What the app is doing now. One place, one name (Sports used a free-form string). */
    @Volatile var mode: Mode = Mode.Idle
        set(value) { field = value; listeners.forEach { runCatching { it(value) } } }
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Mode) -> Unit>()
    fun onMode(l: (Mode) -> Unit) { listeners.add(l) }

    /** Learned facts the app keeps (each kind shows on the phone page with a "forget" button). */
    val FACT_KINDS = listOf(
        FactKind(Facts.LAST_ADDRESS, "Last address that played, per page", ttlMs = 24 * HOUR, max = 50),
        FactKind(Facts.SERVER_REFERER, "Referer each stream server accepted", ttlMs = 7 * DAY, max = 100),
        FactKind(Facts.OFFLINE, "Events whose stream was offline (for 15 min)", ttlMs = 15 * 60_000L, max = 50),
        FactKind(Facts.BAD_SOURCE, "Streams that kept stalling (tried last for 4 h)", ttlMs = 4 * HOUR, max = 50),
        FactKind(Facts.LIST_SHAPE, "What one event row looks like on each list site", ttlMs = 60 * DAY, max = 60),
        FactKind(Facts.QUICK_READ, "List sites that read the quick way (or need the browser)", ttlMs = 30 * DAY, max = 100),
    )

    fun init(ctx: Context) {
        app = ctx.applicationContext
        settings = Settings(FileSlot(File(app.filesDir, "settings.json")))
        facts = FactStore(FileSlot(File(app.filesDir, "facts.json")), FACT_KINDS, onProblem = { log.addOnce("fact-kind:$it", Area.APP, it) })
        settings.loadNote?.let { log.add(Area.APP, it) }
    }

    fun log(area: Area, text: String) { log.add(area, text) }

    /** One more [what] (a failure's label) in today's line of the 7-day tally. */
    fun tally(what: String) {
        settings.set("failure_tally", com.streamlink.core.rescue.FailureTally.add(settings.string("failure_tally", "{}"), java.time.LocalDate.now().toString(), what))
    }

    /** The report text the user copies ("What happened?"). */
    fun report(): String {
        val head = listOfNotNull(
            "StreamLink Next build ${BuildConfig.VERSION_CODE} (${BuildConfig.CHANNEL}) on Android ${Build.VERSION.RELEASE}",
            BuildChecks.summary(),
            com.streamlink.core.rescue.FailureTally.summary(settings.string("failure_tally", "{}"),
                (0 until com.streamlink.core.rescue.FailureTally.DAYS).map { java.time.LocalDate.now().minusDays(it.toLong()).toString() }),
        )
        return ReportText.render(log.currentPlay(), ZoneId.systemDefault(), head)
    }

    private const val HOUR = 60 * 60 * 1000L
    private const val DAY = 24 * HOUR
}

/** What the app is doing. The phone page and the list reader read it (list reads pause during video). */
sealed interface Mode {
    object Idle : Mode
    object Finding : Mode
    object Playing : Mode
    object SitePlayer : Mode
    val name: String get() = javaClass.simpleName.lowercase()
}

/** Fact kind ids. */
object Facts {
    const val LAST_ADDRESS = "last_address"
    const val SERVER_REFERER = "server_referer"
    const val QUICK_READ = "quick_read"
    const val OFFLINE = "offline"
    const val LIST_SHAPE = "list_shape"
    const val BAD_SOURCE = "bad_source"
}

/** A [TextSlot] in a file, written whole through a temporary file so a crash never leaves half a document. */
class FileSlot(private val file: File) : TextSlot {
    override fun read(): String? = try { if (file.exists()) file.readText() else null } catch (_: Exception) { null }
    override fun write(text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
    }

    fun writeBytes(bytes: ByteArray) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) { file.writeBytes(bytes); tmp.delete() }
    }
}

class NextApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
        Timing.sink = { Graph.log(Area.TIMING, it) }
        androidx.media3.extractor.ts.LenientLog.sink = androidx.media3.extractor.ts.LenientLog.Sink { Graph.log(Area.PLAY, it) }
        Crashes.install(this)
        Net.init(this)
        // Remote inspection of the hidden browser is off unless switched on in Diagnostics (review, 2026-12-16).
        if (Graph.settings.bool("debug_inspect")) WebView.setWebContentsDebuggingEnabled(true)
        PhoneServer.start(this)
        Lists.init()
        Scores.start()
        Graph.log(Area.APP, "StreamLink Next started (build ${BuildConfig.VERSION_CODE})")
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= CrashText.TRIM_RUNNING_LOW) Graph.log(Area.MEMORY, CrashText.memoryText(level))
    }
}

/** Crash and exit recorder: a crash is written at once, and reported at the top of the next report. */
object Crashes {
    private fun file(ctx: Context) = File(ctx.filesDir, "crash.txt")
    private val TIME = DateTimeFormatter.ofPattern("MMM d HH:mm:ss")
    private fun fmt(ms: Long) = TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { file(app).writeText(CrashText.record(System.currentTimeMillis(), t.name, e)) } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }
        thread(isDaemon = true, name = "crash-read") { readLast(app) }
    }

    private fun readLast(ctx: Context) {
        try {
            val f = file(ctx)
            if (f.exists()) {
                val lines = CrashText.crashLines(f.readText(), ::fmt)
                lines.forEach { Graph.log.pin(Area.CRASH, it) }
                if (lines.isNotEmpty()) Diagnostics.addExit(f.lastModified(), lines.joinToString("\n"))
                f.delete()
            }
            if (Build.VERSION.SDK_INT >= 30) {
                val am = ctx.getSystemService(ActivityManager::class.java) ?: return
                val exits = am.getHistoricalProcessExitReasons(null, 0, 8)
                val seen = Graph.settings.long("last_exit_reported")
                val newest = exits.maxOfOrNull { it.timestamp } ?: return
                if (!CrashText.shouldReport(newest, seen)) return
                Graph.settings.set("last_exit_reported", newest)
                // Newest first; only the app's own process ending badly (not the browser's helpers, not a normal close).
                val last = exits.firstOrNull { CrashText.shouldReport(it.timestamp, seen) && CrashText.worthReporting(it.reason, it.processName, ctx.packageName) } ?: return
                val line = CrashText.exitLine(last.reason, last.importance, fmt(last.timestamp), last.description, last.status)
                Graph.log.pin(Area.CRASH, line)
                Diagnostics.addExit(last.timestamp, line)
            }
        } catch (_: Throwable) {}
    }
}
