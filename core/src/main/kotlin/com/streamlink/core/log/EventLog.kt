package com.streamlink.core.log

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Which part of the app wrote a line. The short [tag] starts every report line ("[FIND] Stream seen after 4.2 s"), so
 * agents can search a report by area.
 */
enum class Area(val tag: String) {
    APP("APP"), FIND("FIND"), CHECK("CHECK"), PLAY("PLAY"), RESCUE("RESCUE"), LIST("LIST"), SCORES("SCORES"),
    HOME("HOME"), PHONE("PHONE"), NET("NET"), UPDATE("UPDATE"), CRASH("CRASH"), MEMORY("MEMORY"), TIMING("TIMING"),
}

/** One report line. [at] is wall-clock milliseconds. */
data class LogEvent(val at: Long, val area: Area, val text: String)

/**
 * The app's one event log (StreamLink Next). Every part of the app writes here; the "What happened?" report is a
 * rendering of it ([ReportText]). Thread-safe, bounded (oldest lines drop first), no Android code: the Android side
 * only adds file saving.
 *
 * A "play" starts with [startPlay]: the report the user copies shows the lines since the last start, plus the pinned
 * lines (last exit, crash) that must survive a new play.
 */
class EventLog(private val capacity: Int = 3_000, private val clock: () -> Long = System::currentTimeMillis) {
    private val lines = ArrayDeque<LogEvent>()
    private val pinned = ArrayList<LogEvent>()
    private val once = HashSet<String>()
    private var playStart = 0L

    @Synchronized fun add(area: Area, text: String): LogEvent {
        val e = LogEvent(clock(), area, text.replace('\n', ' '))
        lines.addLast(e)
        while (lines.size > capacity) lines.removeFirst()
        return e
    }

    /** Adds the line only the first time [key] is seen in this app run (e.g. a playlist fix per tag). */
    @Synchronized fun addOnce(key: String, area: Area, text: String): Boolean {
        if (!once.add(key)) return false
        add(area, text)
        return true
    }

    /** A line kept at the top of every report until [clearPinned] (crash records, last exit). */
    @Synchronized fun pin(area: Area, text: String) { pinned.add(LogEvent(clock(), area, text)) }

    @Synchronized fun clearPinned() = pinned.clear()

    /** A new play: the report starts here. */
    @Synchronized fun startPlay() { playStart = clock() }

    /** The pinned lines, then this play's lines. */
    @Synchronized fun currentPlay(): List<LogEvent> = pinned.toList() + lines.filter { it.at >= playStart }

    @Synchronized fun all(): List<LogEvent> = pinned.toList() + lines.toList()
}

/** Turns log lines into the text the user copies. */
object ReportText {
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun line(e: LogEvent, zone: ZoneId): String =
        CLOCK.format(Instant.ofEpochMilli(e.at).atZone(zone)) + " [" + e.area.tag + "] " + e.text

    fun render(events: List<LogEvent>, zone: ZoneId, header: List<String> = emptyList()): String =
        (header + events.map { line(it, zone) }).joinToString("\n")
}

/**
 * Removes addresses from report text for "Copy for Claude" (the user's privacy rule: report lines with only the
 * addresses removed). Each distinct address becomes "<address N>" with its host kept as "<address N: host>" only when
 * [keepHosts] is set. The same address keeps the same number throughout one text, so lines stay comparable.
 */
object Redact {
    private val URL = Regex("""\bhttps?://[^\s"'<>)\]]+""", RegexOption.IGNORE_CASE)
    /** A bare host as the log writes it ("cdn.example.st", "cdn.example.st/…/index.m3u8"); the last label starts with a letter, so numbers ("1.2 s") don't match. */
    private val HOST = Regex("""(?<![\w@/.-])(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z][a-z0-9-]*[a-z](?![\w-])(?:/[^\s"'<>)\]]*)?""", RegexOption.IGNORE_CASE)

    private val ANY = Regex(URL.pattern + "|" + HOST.pattern, RegexOption.IGNORE_CASE)

    fun addresses(text: String, keepHosts: Boolean = false): String {
        val seen = LinkedHashMap<String, Int>()
        fun mark(key: String, host: String): String {
            val n = seen.getOrPut(key.lowercase()) { seen.size + 1 }
            return if (!keepHosts) "<address $n>" else "<address $n: $host>"
        }
        // One pass over both shapes, so a kept host in a replacement is never redacted again.
        return ANY.replace(text) { m ->
            when {
                URL.matches(m.value) -> mark(m.value, hostOf(m.value))
                isCodeName(m.value) -> m.value
                else -> mark("host:" + m.value, m.value.substringBefore('/'))
            }
        }
    }

    /** Code roots that crash lines start with ("java.lang.IllegalStateException", "com.streamlink.core.rescue.PlayerBrain.step"). */
    private val CODE_ROOTS = setOf("java", "javax", "kotlin", "kotlinx", "android", "androidx", "dalvik", "libcore", "sun", "com", "org")
    /** File endings in crash lines and log text ("PlayerBrain.kt", "facts.json"); none of them is a real web ending. */
    private val FILE_ENDINGS = setOf("kt", "kts", "java", "json", "js", "html", "xml", "txt", "png", "jpg", "m3u8", "mpd")

    /**
     * A code or file name that only looks like a host. Crash lines are full of them, and blanking them made the crash
     * unreadable. A two-part name under a code root ("android.com") still counts as a host unless it has a capital
     * letter ("kotlin.Result"), so short real sites stay hidden.
     */
    private fun isCodeName(match: String): Boolean {
        if ('/' in match) return false
        val labels = match.split('.')
        if (labels.last().lowercase() in FILE_ENDINGS) return true
        return labels.first() in CODE_ROOTS && (labels.size >= 3 || match.any { it.isUpperCase() })
    }

    private fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':')
}
