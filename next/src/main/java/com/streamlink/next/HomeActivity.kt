package com.streamlink.next

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.streamlink.core.UpdateState

/**
 * Home (StreamLink Next, Phase 1): how to send a link from the phone (QR code, address, pairing code), the report,
 * and updates. Phase 2 adds the featured card and the Live games / lists rows.
 */
class HomeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var address: android.widget.TextView
    private lateinit var qr: ImageView
    private lateinit var updateLine: android.widget.TextView
    private lateinit var updateButton: android.widget.TextView
    private var shownAddress: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ctx = this
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            val p = Ui.dp(ctx, 48)
            setPadding(p, Ui.dp(ctx, 36), p, p)
        }
        root.addView(Ui.text(ctx, "StreamLink Next", Ui.Type.DISPLAY))
        root.addView(Ui.text(ctx, "Build ${BuildConfig.VERSION_CODE} · early version", Ui.Type.META, Ui.TEXT2))

        val card = Ui.card(ctx)
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        qr = ImageView(ctx).apply { setBackgroundColor(Color.WHITE); val p = Ui.dp(ctx, 8); setPadding(p, p, p, p) }
        body.addView(qr, LinearLayout.LayoutParams(Ui.dp(ctx, 180), Ui.dp(ctx, 180)))
        val words = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(ctx, 32), 0, 0, 0) }
        words.addView(Ui.text(ctx, "Send a link from your phone", Ui.Type.TITLE))
        words.addView(Ui.text(ctx, "Scan the code, or open this address on a phone on the same Wi-Fi:", Ui.Type.BODY, Ui.TEXT2).apply { setPadding(0, Ui.dp(ctx, 8), 0, 0) })
        address = Ui.text(ctx, "Starting…", Ui.Type.TITLE, Ui.ACCENT).apply { setPadding(0, Ui.dp(ctx, 8), 0, 0) }
        words.addView(address)
        words.addView(Ui.text(ctx, "Pairing code: ${PhoneServer.pin}", Ui.Type.TITLE).apply { setPadding(0, Ui.dp(ctx, 16), 0, 0) })
        body.addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(body)
        root.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(ctx, 24) })

        updateLine = Ui.text(ctx, "", Ui.Type.META, Ui.WARN).apply { setPadding(0, Ui.dp(ctx, 16), 0, 0) }
        root.addView(updateLine)
        updateButton = Ui.button(ctx, "Check for updates") {
            if (UpdateState.phase == UpdateState.Phase.READY) Updater.install(ctx) else Updater.check(ctx, manual = true)
        }
        val report = Ui.button(ctx, "What happened?", primary = false) { startActivity(Intent(ctx, ReportActivity::class.java)) }
        root.addView(Ui.row(ctx, 16, report, updateButton).apply { setPadding(0, Ui.dp(ctx, 16), 0, 0) })

        setContentView(FrameLayout(ctx).apply { addView(root) })
        report.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        Graph.mode = Mode.Idle
        Updater.listener = { main.post { drawUpdate() } }
        drawUpdate()
        tick()
        Updater.checkIfDue(this)
    }

    override fun onPause() {
        super.onPause()
        Updater.listener = null
        main.removeCallbacksAndMessages(null)
    }

    /** The address can change (Wi-Fi reconnects) and the server starts a moment after the app. */
    private fun tick() {
        val a = PhoneServer.address()
        if (a != shownAddress) {
            shownAddress = a
            address.text = a ?: "Waiting for the network…"
            qr.setImageBitmap(a?.let { qrBitmap(it, Ui.dp(this, 164)) })
        }
        main.postDelayed({ tick() }, 3_000)
    }

    private fun drawUpdate() {
        updateLine.text = when (UpdateState.phase) {
            UpdateState.Phase.READY -> "Build ${UpdateState.build} is ready. Press Install to update."
            UpdateState.Phase.DOWNLOADING -> "Downloading build ${UpdateState.build}… ${UpdateState.percent.coerceAtLeast(0)}%"
            UpdateState.Phase.INSTALLING -> "Installing build ${UpdateState.build}…"
            UpdateState.Phase.NONE -> UpdateState.message
        }
        updateButton.text = if (UpdateState.phase == UpdateState.Phase.READY) "Install update" else "Check for updates"
    }

    private fun qrBitmap(text: String, size: Int): Bitmap? = try {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 0))
        val px = IntArray(size * size) { i -> if (m.get(i % size, i / size)) Color.BLACK else Color.WHITE }
        Bitmap.createBitmap(px, size, size, Bitmap.Config.RGB_565)
    } catch (_: Exception) { null }
}
