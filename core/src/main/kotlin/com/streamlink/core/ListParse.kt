package com.streamlink.core

import org.json.JSONObject
import java.time.ZoneId

/**
 * A site's list recipe from recipes.json (ported from Sports' ListRecipes, without the Android loading: StreamLink
 * Next loads and checks the file with [com.streamlink.core.recipes.RecipeBook]). [item] null = a site entry with only
 * settings (a [zone], a [feed]): its rows are read automatically.
 */
data class ListRecipe(
    val host: String,
    val item: String?,
    val title: String? = null,
    val subtitle: String? = null,
    val time: String? = null,
    val link: String? = null,
    val section: String? = null,
    val live: String? = null,
    /** Time zone for times the page writes with no zone label; labelled times still win. */
    val zone: ZoneId? = null,
    /** The site's data file to read instead of drawing the page ("feed", [FeedRecipe]). */
    val feed: FeedRecipe.Feed? = null,
) {
    /** The JSON handed to list-extract.js. */
    fun toJson(): String {
        val o = JSONObject()
        o.put("host", host); item?.let { o.put("item", it) }
        title?.let { o.put("title", it) }; subtitle?.let { o.put("subtitle", it) }; time?.let { o.put("time", it) }
        link?.let { o.put("link", it) }; section?.let { o.put("section", it) }; live?.let { o.put("live", it) }
        return o.toString()
    }

    companion object {
        private fun normHost(h: String?): String = (h ?: "").trim().lowercase().removePrefix("www.").trimEnd('.')

        /** Reads recipes.json text; bad JSON gives an empty list. Entries need "host" plus "item", a valid "zone", "habit" or "feed". Never throws. */
        fun parse(json: String): List<ListRecipe> {
            val sites = try { (MiniJson.parse(json) as? Map<*, *>)?.get("sites") as? List<*> } catch (_: Exception) { null } ?: return emptyList()
            val out = ArrayList<ListRecipe>()
            for (e in sites) {
                val m = e as? Map<*, *> ?: continue
                val host = normHost(m["host"] as? String)
                val item = (m["item"] as? String)?.trim()?.ifEmpty { null }
                val zone = zoneOf(m["zone"] as? String)
                val feed = try { FeedRecipe.parse(m["feed"] as? Map<*, *>) } catch (_: Throwable) { null }
                val habit = m["habit"] is Map<*, *>
                if (host.isEmpty() || (item == null && zone == null && !habit && feed == null)) continue
                fun opt(k: String) = (m[k] as? String)?.trim()?.ifEmpty { null }
                out.add(ListRecipe(host, item, opt("title"), opt("subtitle"), opt("time"), opt("link"), opt("section"), opt("live"), zone, feed))
            }
            return out
        }

        fun zoneOf(raw: String?): ZoneId? {
            val t = raw?.trim().orEmpty()
            if (t.isEmpty()) return null
            return try { ZoneId.of(t) } catch (_: Exception) { null }
        }

        /** The recipe for this host (exact or a parent domain; most specific wins), else one for the same site name on another ending. */
        fun match(recipes: List<ListRecipe>, pageHost: String?): ListRecipe? {
            val h = normHost(pageHost)
            if (h.isEmpty()) return null
            recipes.filter { h == it.host || h.endsWith("." + it.host) }.maxByOrNull { it.host.length }?.let { return it }
            return recipes.firstOrNull { SiteKey.sameName(h, it.host) }
        }

        /** A data-file address written for the recipe's host, pointed at [pageHost] when the site moved to another ending. */
        fun followMove(feedUrl: String, recipeHost: String, pageHost: String?): String {
            val page = normHost(pageHost)
            if (page.isEmpty() || page == recipeHost || page.endsWith(".$recipeHost")) return feedUrl
            val fh = SiteKey.of(SiteKey.hostOf(feedUrl)) ?: return feedUrl
            if (fh != recipeHost) return feedUrl
            return SiteKey.withHost(feedUrl, page) ?: feedUrl
        }
    }
}

/** What list-extract.js answered, made safe and typed (ported from Sports' IndexReader.parseExtraction). Pure. */
object ListParse {
    class Extraction(
        val result: ListResult,
        val debug: String,
        val textLen: Int = 0,
        val loading: Boolean = false,
        val frames: List<FramePick.Frame> = emptyList(),
        val shape: String = "",
        val shapeTimed: Double = 0.0,
    ) {
        /** Rows with no address of their own (opened by a click on the list page). */
        val clickRows: Int get() = result.items.count { ClickRef.isClickUrl(it.url) }
    }

    /** Absolute http(s) addresses only, no ad networks or TV-local addresses, start times read with [DateGuess]. */
    fun extraction(
        json: String,
        fallbackUrl: String,
        recipeHost: String?,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        hostBlocked: (String?) -> Boolean = { PageRules.isBlockedHost(it) || PageRules.isLocalHost(it, null) },
    ): Extraction {
        val root = MiniJson.parse(json) as Map<*, *>
        val items = ArrayList<ListItem>()
        for (o in (root["items"] as? List<*>) ?: emptyList<Any?>()) {
            val m = o as? Map<*, *> ?: continue
            val url = (m["url"] as? String)?.trim().orEmpty()
            val uri = try { java.net.URI(url) } catch (_: Exception) { continue }
            if (uri.scheme?.lowercase() !in listOf("http", "https") || uri.host == null) continue
            if (hostBlocked(uri.host)) continue
            val title = (m["title"] as? String)?.trim().orEmpty()
            if (title.isEmpty()) continue
            val timeText = (m["timeText"] as? String)?.trim().orEmpty()
            val section = (m["section"] as? String)?.trim().orEmpty()
            val datetime = (m["datetime"] as? String)?.trim()?.ifEmpty { null }
            items.add(
                ListItem(
                    title = title,
                    subtitle = (m["subtitle"] as? String)?.trim().orEmpty(),
                    url = url,
                    startMillis = DateGuess.guess(timeText, section, now, zone, datetime),
                    timeText = timeText,
                    section = section,
                    liveHint = m["liveHint"] == true,
                    imageUrl = (m["imageUrl"] as? String)?.ifEmpty { null },
                )
            )
        }
        val method = if (root["method"] == "recipe" && recipeHost != null) "recipe:$recipeHost" else "automatic"
        val result = ListResult(
            pageUrl = (root["pageUrl"] as? String)?.ifEmpty { null } ?: fallbackUrl,
            pageTitle = (root["pageTitle"] as? String).orEmpty(),
            items = items,
            method = method,
            error = null,
        )
        val frames = ((root["frames"] as? List<*>) ?: emptyList<Any?>()).mapNotNull { o ->
            val m = o as? Map<*, *> ?: return@mapNotNull null
            FramePick.Frame((m["src"] as? String).orEmpty(), (m["pct"] as? Double) ?: 0.0, m["same"] == true, m["vis"] == true)
        }
        return Extraction(
            result, (root["debug"] as? String).orEmpty(),
            textLen = (root["textLen"] as? Double)?.toInt() ?: 0,
            loading = root["loading"] == true,
            frames = frames,
            shape = (root["shape"] as? String).orEmpty().take(300),
            shapeTimed = (root["shapeTimed"] as? Double) ?: 0.0,
        )
    }
}
