package com.streamlink.next

import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import com.streamlink.core.log.Area

/** What to do with a hidden browser that Android closed (a crash, or low memory). */
object Browser {
    /** Takes the dead [view] off the screen and destroys it, with one report line. The view must not be used again. */
    fun dispose(view: WebView, detail: RenderProcessGoneDetail?, area: Area) {
        val crashed = try { detail?.didCrash() ?: false } catch (_: Throwable) { false }
        Graph.log(area, "The TV closed the browser (" + (if (crashed) "it crashed" else "low memory") + "); the app goes on")
        try { (view.parent as? ViewGroup)?.removeView(view) } catch (_: Throwable) {}
        try { view.destroy() } catch (_: Throwable) {}
    }
}
