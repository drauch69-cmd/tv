package com.streamlink.next

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.streamlink.core.PhotoFade
import com.streamlink.core.PhotoFrame
import com.streamlink.core.SportPhotoRules
import com.streamlink.core.Sports
import com.streamlink.core.log.Area
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * One photo per sport for the home screen's featured card (StreamLink Next). The user uploads them from the phone
 * page; they stay on the TV only. Photo files live in the app's files folder; each sport's focus point (the spot kept
 * in view) and fade sit in the settings document under "sport_photos". Pure rules (size, type, fade curve, cover fit)
 * live in core.
 */
object SportPhotos {
    private const val SETTINGS_KEY = "sport_photos"
    const val DEFAULT_ASPECT = 3.3f

    /** Bumped on every change, so a screen knows to reload its photo. */
    val version = AtomicInteger(0)

    /** Width / height of the home featured card on this TV, reported to the phone so its crop box matches. */
    @Volatile var cardAspect: Float = DEFAULT_ASPECT

    /** The photo last decoded and handed out, so redraws don't decode again. */
    private class Decoded(val league: String, val stamp: Long, val bitmap: Bitmap)
    @Volatile private var cached: Decoded? = null

    private fun dir(): File = File(Graph.app.filesDir, "sport-photos").apply { mkdirs() }
    private fun file(league: String): File = File(dir(), "$league.img")

    /** Every sport's entry (league -> {x, y, at, fw, fd}), as a copy: callers never change the stored document. */
    private fun all(): JSONObject = Graph.settings.obj(SETTINGS_KEY)?.let { JSONObject(it.toString()) } ?: JSONObject()
    private fun entry(league: String): JSONObject = all().optJSONObject(league) ?: JSONObject()

    /** Stores one sport's entry (null removes it) and tells the screens. */
    @Synchronized
    private fun write(league: String, e: JSONObject?) {
        val doc = all()
        if (e == null) doc.remove(league) else doc.put(league, e)
        Graph.settings.set(SETTINGS_KEY, doc)
        version.incrementAndGet()
    }

    fun has(league: String): Boolean = SportPhotoRules.validLeague(league) && file(league).isFile

    /** The photo's raw bytes (for the phone page), or null if the sport has none. */
    fun bytes(league: String): ByteArray? {
        if (!has(league)) return null
        return try { file(league).readBytes() } catch (_: IOException) { null }
    }

    /** Saves an upload; null on success, else a plain reason. Resets the focus point to the middle; keeps the fade. */
    @Synchronized
    fun save(league: String, bytes: ByteArray): String? {
        if (!SportPhotoRules.validLeague(league)) return "Unknown sport"
        if (!SportPhotoRules.acceptable(bytes)) return "That isn't a JPEG or PNG photo under 3 MB"
        val tmp = File(dir(), "$league.tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file(league))) throw IOException("rename failed")
        } catch (_: IOException) {
            tmp.delete()
            return "Couldn't save the photo"
        }
        write(league, entry(league).apply {
            put("x", 0.5)
            put("y", 0.5)
            put("at", System.currentTimeMillis())
        })
        cached = null
        Graph.log(Area.APP, "Sport photo saved for ${Sports.label(league)} (${bytes.size / 1024} KB)")
        return null
    }

    /** The focus point as image fractions (x, y); the middle if none was set. */
    fun focus(league: String): Pair<Float, Float> {
        val e = entry(league)
        return e.optDouble("x", 0.5).toFloat() to e.optDouble("y", 0.5).toFloat()
    }

    @Synchronized
    fun setFocus(league: String, x: Float, y: Float): Boolean {
        if (!has(league)) return false
        write(league, entry(league).apply {
            put("x", x.coerceIn(0f, 1f).toDouble())
            put("y", y.coerceIn(0f, 1f).toDouble())
        })
        return true
    }

    /** (width, darkness) of the fade; the defaults until the user moves the sliders. */
    fun fade(league: String): Pair<Float, Float> {
        val e = entry(league)
        return e.optDouble("fw", PhotoFade.DEFAULT_WIDTH.toDouble()).toFloat() to
            e.optDouble("fd", PhotoFade.DEFAULT_DARK.toDouble()).toFloat()
    }

    /** The phone's fade sliders. No upload needed: the fade also applies to city photos (user, 2026-11-20). */
    @Synchronized
    fun setFade(league: String, width: Float, dark: Float): Boolean {
        if (!SportPhotoRules.validLeague(league)) return false
        write(league, entry(league).apply {
            put("fw", width.coerceIn(PhotoFade.MIN_WIDTH, 1f).toDouble())
            put("fd", dark.coerceIn(0f, 1f).toDouble())
        })
        return true
    }

    /** Deletes the photo and forgets its focus point and fade. False if there was no photo file. */
    @Synchronized
    fun remove(league: String): Boolean {
        if (!SportPhotoRules.validLeague(league)) return false
        val gone = file(league).delete()
        write(league, null)
        cached = null
        Graph.log(Area.APP, "Sport photo removed for ${Sports.label(league)}")
        return gone
    }

    /** GET /photos for the phone page: every sport, whether it has a photo, its focus point and fade, and the card's shape. */
    fun json(): String {
        val arr = JSONArray()
        for (lg in Sports.ALL) {
            val (x, y) = focus(lg)
            val (fw, fd) = fade(lg)
            arr.put(JSONObject().put("league", lg).put("name", Sports.label(lg)).put("has", has(lg))
                .put("x", x.toDouble()).put("y", y.toDouble()).put("at", entry(lg).optLong("at", 0L))
                .put("fw", fw.toDouble()).put("fd", fd.toDouble()))
        }
        return JSONObject().put("photos", arr).put("aspect", cardAspect.toDouble()).toString()
    }

    /**
     * The photo shrunk to about [w]x[h] pixels, or null if the sport has none or it can't be read. Call off the main
     * thread: it decodes the file.
     */
    fun bitmap(league: String, w: Int, h: Int): Bitmap? {
        if (!has(league)) return null
        val f = file(league)
        val stamp = f.lastModified() xor (w.toLong() shl 20) xor h.toLong()
        cached?.let { if (it.league == league && it.stamp == stamp) return it.bitmap }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = PhotoFrame.sampleSize(bounds.outWidth, bounds.outHeight, w, h)
        }
        var b: Bitmap = try { BitmapFactory.decodeFile(f.path, opts) } catch (_: OutOfMemoryError) { null } ?: return null

        // The decode steps are powers of two; trim to the exact cover size so the GPU uploads and draws fewer pixels.
        PhotoFrame.coverSize(b.width, b.height, w, h)?.let { (tw, th) ->
            try {
                val scaled = Bitmap.createScaledBitmap(b, tw, th, true)
                if (scaled !== b) b.recycle()
                b = scaled
            } catch (_: OutOfMemoryError) {
            }
        }
        cached = Decoded(league, stamp, b)
        return b
    }
}
