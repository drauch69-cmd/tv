package com.streamlink.next

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.security.MessageDigest

/**
 * Team logos from ESPN (StreamLink Next): kept on disk (they rarely change) and in a small memory cache, decoded at
 * the size shown. Only https addresses on ESPN's image host are fetched.
 */
object Logos {
    private val main = Handler(Looper.getMainLooper())
    private val memory = LruCache<String, Bitmap>(80)
    private val pending = HashSet<String>()

    /** Shows the logo in [view] (sized [px]); the view keeps its tag so a reused view never gets a late, wrong logo. */
    fun show(view: ImageView, url: String, px: Int) {
        view.tag = url
        view.setImageDrawable(null)
        if (!url.startsWith("https://a.espncdn.com/")) return
        memory.get(url)?.let { view.setImageBitmap(it); return }
        Net.executor.execute {
            val bmp = load(url, px)
            main.post { if (bmp != null && view.tag == url) view.setImageBitmap(bmp) }
        }
    }

    private fun load(url: String, px: Int): Bitmap? {
        synchronized(pending) { if (!pending.add(url)) return null }
        try {
            val f = File(File(Graph.app.cacheDir, "logos").apply { mkdirs() }, hash(url) + ".png")
            if (!f.isFile || f.length() == 0L) {
                val c = Net.open(url, chrome = false)
                if (c.responseCode != 200) return null
                val bytes = c.inputStream.use { it.readBytes() }
                if (bytes.size > 512 * 1024) return null
                FileSlot(f).writeBytes(bytes)
            }
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, opts)
            var sample = 1
            while (opts.outWidth / (sample * 2) >= px && opts.outHeight / (sample * 2) >= px) sample *= 2
            val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            memory.put(url, bmp)
            return bmp
        } catch (_: Exception) {
            return null
        } finally {
            synchronized(pending) { pending.remove(url) }
        }
    }

    private fun hash(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
