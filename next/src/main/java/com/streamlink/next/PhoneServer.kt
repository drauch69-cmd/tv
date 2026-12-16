package com.streamlink.next

import android.content.Context
import android.content.Intent
import com.streamlink.core.HostCheck
import com.streamlink.core.SportPhotoRules
import com.streamlink.core.UpdateState
import com.streamlink.core.log.Area
import com.streamlink.core.log.Redact
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * The phone page the TV serves (StreamLink Next). A small HTTP server on 8080 (8081 if taken). Versioned API under
 * /api/v1/. Two guards on every API call:
 * - the Host header must be a local address (stops DNS-rebinding pages on the phone from driving the TV);
 * - a 4-digit pairing PIN, shown on the TV, sent as `X-Pin` (stops anyone else on the Wi-Fi).
 */
object PhoneServer {
    const val PORTS_FIRST = 8080
    private const val MAX_BODY = 64 * 1024
    private const val MAX_IMPORT = 60 * 1024 * 1024
    /** Switches the phone page may set, with their defaults. */
    private val SWITCHES = mapOf("tunneling" to true, "head_start" to true, "debug_inspect" to false, "demo" to false)
    private val pool = Executors.newFixedThreadPool(3)
    @Volatile var port = 0
        private set

    /** The player listens here for remote buttons from the phone ("play_pause", "live", "back", "sources"). */
    @Volatile var remote: ((String) -> Unit)? = null

    /** The pairing PIN, kept in settings so it survives restarts. */
    val pin: String
        get() = Graph.settings.string("phone_pin").ifEmpty { null } ?: String.format(java.util.Locale.US, "%04d", SecureRandom().nextInt(10000))
            .also { Graph.settings.set("phone_pin", it) }

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        thread(isDaemon = true, name = "phone-server") {
            val server = listOf(PORTS_FIRST, PORTS_FIRST + 1).firstNotNullOfOrNull { p ->
                try { ServerSocket(p) } catch (_: Exception) { null }
            }
            if (server == null) {
                Graph.log(Area.PHONE, "Phone page could not start: ports $PORTS_FIRST and ${PORTS_FIRST + 1} are both taken")
                return@thread
            }
            port = server.localPort
            Graph.log(Area.PHONE, "Phone page ready on port $port")
            while (true) {
                val s = try { server.accept() } catch (_: Exception) { continue }
                pool.execute { serve(app, s) }
            }
        }
    }

    fun address(): String? = Net.localIp()?.let { ip -> if (port == 0) null else "http://$ip:$port" }

    private class Req(val method: String, val path: String, val query: String, val headers: Map<String, String>, val bytes: ByteArray) {
        val body: String get() = String(bytes, Charsets.UTF_8)
    }

    private fun serve(ctx: Context, s: Socket) {
        s.use { sock ->
            try {
                sock.soTimeout = 10_000
                val input = BufferedInputStream(sock.getInputStream())
                val req = read(input) ?: return
                val out = sock.getOutputStream()
                route(ctx, req, out)
            } catch (_: SocketTimeoutException) {
            } catch (e: Exception) {
                Graph.log(Area.PHONE, "Phone page error: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun read(input: InputStream): Req? {
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) break
            if (head.size() > 16 * 1024) return null
        }
        val lines = head.toString("UTF-8").split("\r\n")
        val first = lines.first().split(" ")
        if (first.size < 2) return null
        val headers = lines.drop(1).mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
        }.toMap()
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        val path = first[1].substringBefore('?')
        val query = first[1].substringAfter('?', "")
        val limit = when (path) {
            "/api/v1/import", "/api/v1/restore" -> MAX_IMPORT
            "/api/v1/photo/upload" -> SportPhotoRules.MAX_BYTES
            else -> MAX_BODY
        }
        if (len > limit) return null
        val body = ByteArray(len)
        var got = 0
        while (got < len) {
            val n = input.read(body, got, len - got)
            if (n < 0) break
            got += n
        }
        return Req(first[0], path, query, headers, if (got == len) body else body.copyOf(got))
    }

    private fun route(ctx: Context, r: Req, out: OutputStream) {
        if (!HostCheck.isLocal(r.headers["host"] ?: "")) return send(out, 403, "text/plain", "Open this page by the TV's address.")
        if (r.method == "GET" && (r.path == "/" || r.path == "/index.html")) {
            val html = ctx.assets.open("next-phone.html").bufferedReader().use { it.readText() }
            return send(out, 200, "text/html; charset=utf-8", html)
        }
        if (!r.path.startsWith("/api/v1/")) return send(out, 404, "text/plain", "Not found")
        val paired = r.headers["x-pin"] == pin
        val api = r.path.removePrefix("/api/v1/")
        if (api == "hello") return json(out, JSONObject().put("paired", paired).put("app", "StreamLink Next"))
        if (!paired) return json(out, JSONObject().put("error", "pin"), 401)
        when {
            r.method == "GET" && api == "state" -> json(out, state())
            r.method == "POST" && api == "play" -> {
                val url = body(r).optString("url").trim()
                if (!url.startsWith("http://") && !url.startsWith("https://")) return json(out, JSONObject().put("error", "That isn't a web address."), 400)
                Graph.log(Area.PHONE, "Phone sent a link")
                Recent.add(url, com.streamlink.core.UrlText.host(url))
                ctx.startActivity(Intent(ctx, PlayerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(PlayerActivity.EXTRA_URL, url))
                json(out, JSONObject().put("ok", true))
            }
            r.method == "POST" && api == "remote" -> {
                val key = body(r).optString("key")
                val l = remote
                if (l == null) json(out, JSONObject().put("error", "Nothing is playing."), 409)
                else { android.os.Handler(android.os.Looper.getMainLooper()).post { l(key) }; json(out, JSONObject().put("ok", true)) }
            }
            r.method == "GET" && api == "report" -> {
                send(out, 200, "text/plain; charset=utf-8", Redact.addresses(Graph.report()))
            }
            r.method == "GET" && api == "history" -> {
                val a = JSONArray()
                Diagnostics.history().forEachIndexed { i, e -> a.put(JSONObject().put("i", i).put("at", e.at).put("title", e.title).put("outcome", e.outcome)) }
                json(out, JSONObject().put("plays", a))
            }
            r.method == "GET" && api.startsWith("history/") -> {
                val e = api.removePrefix("history/").toIntOrNull()?.let { Diagnostics.history().getOrNull(it) }
                if (e == null) send(out, 404, "text/plain; charset=utf-8", "No such play")
                else send(out, 200, "text/plain; charset=utf-8", Redact.addresses(e.text))
            }
            r.method == "GET" && api == "diagnostics" -> {
                val sc = JSONArray()
                Diagnostics.scores().forEach { s ->
                    sc.put(JSONObject().put("site", s.site).put("plays", s.plays).put("pictures", s.pictures).put("percent", s.percent)
                        .put("medianMs", s.medianMs ?: -1).put("lastAt", s.lastAt).put("lastOk", s.lastOk))
                }
                val sm = JSONArray()
                Diagnostics.samples().forEach { f -> sm.put(JSONObject().put("name", f.name).put("at", f.lastModified()).put("size", f.length())) }
                json(out, JSONObject().put("scores", sc).put("exits", Diagnostics.exits()).put("samples", sm))
            }
            r.method == "GET" && api.startsWith("samples/") -> {
                val f = Diagnostics.sample(api.removePrefix("samples/"))
                if (f == null) send(out, 404, "text/plain; charset=utf-8", "No such sample")
                else sendBytes(out, 200, "application/zip", f.readBytes(), "Content-Disposition: attachment; filename=\"${f.name}\"\r\n")
            }
            r.method == "GET" && api == "sample" -> {
                val zip = try { SampleRecorder.zip(Graph.report(), BuildConfig.VERSION_NAME) } catch (_: Exception) { null }
                if (zip == null) send(out, 404, "text/plain; charset=utf-8", "Nothing recorded yet")
                else sendBytes(out, 200, "application/zip", zip, "Content-Disposition: attachment; filename=\"${SampleRecorder.fileName()}\"\r\n")
            }
            r.method == "POST" && api == "forget" -> {
                val kind = body(r).optString("kind").ifEmpty { null }
                Graph.facts.forget(kind, null)
                Graph.log(Area.PHONE, "Phone asked to forget " + (kind ?: "everything learned"))
                json(out, state())
            }
            r.method == "GET" && api == "lists" -> json(out, listsJson())
            r.method == "POST" && api == "lists/add" -> {
                val b = body(r)
                val url = b.optString("url").trim()
                if (!url.startsWith("http://") && !url.startsWith("https://")) return json(out, JSONObject().put("error", "That isn't a web address."), 400)
                Lists.add(b.optString("name"), url, sportsOf(b))
                json(out, listsJson())
            }
            r.method == "POST" && api == "lists/rank" -> {
                val b = body(r)
                Lists.setRank(b.optString("id"), b.optInt("rank", 0).takeIf { it >= 1 })
                json(out, listsJson())
            }
            r.method == "POST" && api == "lists/remove" -> { Lists.remove(body(r).optString("id")); json(out, listsJson()) }
            r.method == "POST" && api == "lists/move" -> { Lists.applyMove(body(r).optString("site")); json(out, listsJson()) }
            r.method == "POST" && api == "lists/dismiss" -> { Lists.dismiss(body(r).optString("site")); json(out, listsJson()) }
            r.method == "POST" && api == "lists/remove_site" -> { Lists.removeSite(body(r).optString("site")); json(out, listsJson()) }
            r.method == "POST" && api == "lists/rename" -> {
                val b = body(r)
                Lists.rename(b.optString("id"), b.optString("name"), b.optString("url").ifBlank { null }, if (b.has("sports")) sportsOf(b) else null)
                json(out, listsJson())
            }
            r.method == "POST" && api == "lists/read" -> { Lists.read(body(r).optString("id"), force = true); json(out, listsJson()) }
            r.method == "POST" && api == "setting" -> {
                val b = body(r)
                val key = b.optString("key")
                if (key !in SWITCHES) return json(out, JSONObject().put("error", "unknown setting"), 400)
                // Demo games last until the app restarts (never saved).
                if (key == "demo") { com.streamlink.core.DemoGames.on = b.optBoolean("on"); Lists.poke() }
                else Graph.settings.set(key, b.optBoolean("on"))
                if (key == "tunneling") PlayerActivity.tunnelOffThisRun = false
                Graph.log(Area.PHONE, "Phone set $key " + if (b.optBoolean("on")) "on" else "off")
                json(out, state())
            }
            r.method == "POST" && api == "import" -> {
                val msg = importSports(r.bytes)
                json(out, listsJson().put("message", msg))
            }
            r.method == "POST" && api == "check" -> {
                val b = body(r)
                BuildChecks.answer(b.optString("id"), b.optString("answer"))
                json(out, state())
            }
            r.method == "GET" && api == "backup" -> send(out, 200, "application/json",
                com.streamlink.core.store.NextBackup.make(Graph.settings.export(), Graph.facts.export(), System.currentTimeMillis()))
            r.method == "POST" && api == "restore" -> {
                val p = com.streamlink.core.store.NextBackup.read(r.body, Graph.settings.export())
                val ok = p != null && Graph.settings.import(p.settings)
                if (ok) {
                    p!!.facts?.let { Graph.facts.import(it) }
                    Graph.log(Area.PHONE, "Settings restored from a backup")
                    Lists.poke()
                }
                json(out, listsJson().put("message", if (ok) "Restored: lists, choices and learned facts." else "That file isn't a StreamLink Next backup."))
            }
            r.method == "POST" && api == "update" -> {
                if (UpdateState.phase == UpdateState.Phase.READY) Updater.install(ctx) else Updater.check(ctx, manual = true)
                json(out, JSONObject().put("ok", true))
            }
            r.method == "GET" && api == "teams" -> json(out, FavTeams.json())
            r.method == "POST" && api == "teams/fav" -> {
                val b = body(r)
                val key = b.optString("key")
                if (!Regex("^[a-z]{3}:.{1,60}$").matches(key)) return json(out, JSONObject().put("error", "That isn't a team"), 400)
                FavTeams.set(key, b.optBoolean("on"))
                json(out, FavTeams.json())
            }
            r.method == "GET" && api == "photos" -> send(out, 200, "application/json", SportPhotos.json())
            r.method == "GET" && api == "photo" -> {
                val bytes = SportPhotos.bytes(param(r.query, "league"))
                if (bytes == null) send(out, 404, "text/plain", "No photo")
                else sendBytes(out, 200, if (bytes.isNotEmpty() && bytes[0] == 0x89.toByte()) "image/png" else "image/jpeg", bytes)
            }
            r.method == "POST" && api == "photo/upload" -> {
                val err = SportPhotos.save(param(r.query, "league"), r.bytes)
                if (err == null) json(out, JSONObject().put("ok", true)) else json(out, JSONObject().put("error", err), 400)
            }
            r.method == "POST" && api == "photo/focus" -> {
                val b = body(r)
                val x = SportPhotoRules.focus(b.optString("x"))
                val y = SportPhotoRules.focus(b.optString("y"))
                if (x != null && y != null && SportPhotos.setFocus(b.optString("league"), x, y)) json(out, JSONObject().put("ok", true))
                else json(out, JSONObject().put("error", "No photo for that sport"), 400)
            }
            r.method == "POST" && api == "photo/fade" -> {
                val b = body(r)
                val w = SportPhotoRules.focus(b.optString("w"))
                val d = SportPhotoRules.focus(b.optString("d"))
                if (w != null && d != null && SportPhotos.setFade(b.optString("league"), w, d)) json(out, JSONObject().put("ok", true))
                else json(out, JSONObject().put("error", "That isn't a sport"), 400)
            }
            r.method == "POST" && api == "photo/remove" -> {
                if (SportPhotos.remove(body(r).optString("league"))) json(out, JSONObject().put("ok", true))
                else json(out, JSONObject().put("error", "No photo"), 404)
            }
            r.method == "GET" && api == "cityphotos" -> send(out, 200, "application/json", CityPhotos.json())
            r.method == "GET" && api == "cityphoto" -> {
                val bytes = CityPhotos.bytes(param(r.query, "key"))
                if (bytes == null) send(out, 404, "text/plain", "No photo")
                else sendBytes(out, 200, "image/jpeg", bytes)
            }
            r.method == "POST" && api == "cityphoto/next" -> {
                // The search or download can take a while: wait for it (at most 20 s), then answer.
                val latch = java.util.concurrent.CountDownLatch(1)
                val ok = java.util.concurrent.atomic.AtomicBoolean(false)
                CityPhotos.next(body(r).optString("key")) { ok.set(it); latch.countDown() }
                json(out, JSONObject().put("ok", latch.await(20, java.util.concurrent.TimeUnit.SECONDS) && ok.get()))
            }
            r.method == "POST" && api == "cityphoto/focus" -> {
                val b = body(r)
                val x = SportPhotoRules.focus(b.optString("x"))
                val y = SportPhotoRules.focus(b.optString("y"))
                if (x != null && y != null && CityPhotos.setFocus(b.optString("key"), x, y)) json(out, JSONObject().put("ok", true))
                else json(out, JSONObject().put("error", "No city photo for that place"), 400)
            }
            else -> send(out, 404, "text/plain", "Not found")
        }
    }

    private fun listsJson(): JSONObject {
        val now = System.currentTimeMillis()
        val a = JSONArray()
        com.streamlink.core.Ranking.sorted(Lists.all()).forEach { l ->
            val c = Lists.cached(l.id)
            val items = c?.result?.items.orEmpty()
            a.put(JSONObject().put("id", l.id).put("name", l.name).put("url", l.url).put("sports", JSONArray(l.sports.toList()))
                .put("rank", l.rank ?: 0).put("site", com.streamlink.core.Ranking.siteOf(l))
                .put("events", items.size)
                .put("live", items.count { com.streamlink.core.ListStatus.byTime(it, now) == com.streamlink.core.ListStatus.LIVE })
                .put("readAt", c?.readAt ?: 0).put("reading", Lists.isReading(l.id))
                .put("error", c?.result?.error?.takeIf { !c.result.noEvents } ?: ""))
        }
        val sug = JSONArray()
        Lists.suggestions().forEach { s ->
            sug.put(JSONObject().put("site", s.site).put("kind", s.kind).put("to", s.to))
        }
        return JSONObject().put("lists", a).put("suggestions", sug)
    }

    /** A StreamLink Sports settings backup (zip): its saved lists are added (addresses already saved are skipped). */
    private fun importSports(zip: ByteArray): String {
        val xml = try {
            java.util.zip.ZipInputStream(zip.inputStream()).use { z ->
                generateSequence { z.nextEntry }.firstOrNull { it.name == com.streamlink.core.SportsImport.PREFS_ENTRY }
                    ?.let { z.readBytes().takeIf { b -> b.size < 4 * 1024 * 1024 }?.toString(Charsets.UTF_8) }
            }
        } catch (_: Exception) { null } ?: return "That isn't a StreamLink Sports backup."
        val incoming = com.streamlink.core.SportsImport.lists(xml)
        if (incoming.isEmpty()) return "The backup has no saved lists."
        val n = Lists.importAll(incoming)
        Graph.log(Area.PHONE, "Imported ${n.first} list(s) from a Sports backup (${n.second} already here)")
        return "Added ${n.first} list(s)" + if (n.second > 0) "; ${n.second} were already here." else "."
    }

    private fun sportsOf(b: JSONObject): Set<String> =
        com.streamlink.core.Sports.cleanSet(b.optJSONArray("sports")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList())

    private fun body(r: Req): JSONObject = try { JSONObject(r.body.ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }

    /** One value from a URL query ("league=nfl"); empty when missing. */
    private fun param(query: String, name: String): String =
        query.split('&').firstOrNull { it.substringBefore('=') == name }
            ?.substringAfter('=', "")?.let { URLDecoder.decode(it, "UTF-8") } ?: ""

    private fun state(): JSONObject {
        val facts = JSONArray()
        val all = Graph.facts.all()
        Graph.FACT_KINDS.forEach { k ->
            facts.put(JSONObject().put("kind", k.id).put("label", k.label).put("count", all.count { it.kind == k.id }))
        }
        return JSONObject()
            .put("mode", Graph.mode.javaClass.simpleName.lowercase())
            .put("build", BuildConfig.VERSION_CODE)
            .put("update", UpdateState.message)
            .put("updateReady", UpdateState.phase == UpdateState.Phase.READY)
            .put("facts", facts)
            .put("checks", BuildChecks.json())
            .put("switches", JSONObject().apply {
                SWITCHES.forEach { (k, d) -> put(k, if (k == "demo") com.streamlink.core.DemoGames.on else Graph.settings.bool(k, d)) }
            })
    }

    private fun json(out: OutputStream, o: JSONObject, code: Int = 200) = send(out, code, "application/json", o.toString())

    private fun send(out: OutputStream, code: Int, type: String, text: String) = sendBytes(out, code, type, text.toByteArray(Charsets.UTF_8))

    /** [extra]: more header lines, each ending in CRLF (e.g. a Content-Disposition). */
    private fun sendBytes(out: OutputStream, code: Int, type: String, bytes: ByteArray, extra: String = "") {
        val status = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"; else -> "Error" }
        val head = "HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" + extra +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }
}
