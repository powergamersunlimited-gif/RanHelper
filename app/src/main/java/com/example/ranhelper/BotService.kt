package com.example.ranhelper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class BotService : AccessibilityService() {

    companion object { var instance: BotService? = null }

    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var running = false
    private var panel: LinearLayout? = null
    private var bStart: Button? = null
    private var recorder: RecorderView? = null
    private var holdUntil = 0L
    private var beepAfter = 0L

    private val wm get() = getSystemService(WINDOW_SERVICE) as WindowManager
    private val prefs get() = getSharedPreferences("cfg", 0)
    private fun sw() = wm.currentWindowMetrics.bounds.width()
    private fun sh() = wm.currentWindowMetrics.bounds.height()

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() { stop() }
    override fun onDestroy() {
        stop(); removePanel()
        recorder?.let { wm.removeView(it) }; recorder = null
        instance = null; super.onDestroy()
    }

    // ---------- floating panel ----------

    fun showOverlayAndStart() {
        if (panel == null) showPanel()
        start()
    }

    private fun showPanel() {
        val b1 = Button(this).apply {
            text = if (running) "STOP" else "START"
            setOnClickListener { if (running) stop() else start() }
        }
        val b2 = Button(this).apply {
            text = if (recorder != null) "SAVE" else "REC"
            setOnClickListener { toggleRecord() }
        }
        val b3 = Button(this).apply { text = "TEST"; setOnClickListener { test() } }
        bStart = b1
        val row = LinearLayout(this).apply { addView(b1); addView(b2); addView(b3) }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 380 }
        wm.addView(row, lp)
        panel = row
    }

    private fun removePanel() { panel?.let { wm.removeView(it) }; panel = null }

    private fun toggleRecord() {
        val r = recorder
        if (r == null) {
            stop()
            val rv = RecorderView(this)
            wm.addView(rv, WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT))
            recorder = rv
            Toast.makeText(this, "Recording: draw your taps/drags, then press SAVE", Toast.LENGTH_LONG).show()
        } else {
            val n = r.save(this, sw(), sh())
            wm.removeView(r); recorder = null
            prefs.edit().putBoolean("macroOn", n > 0).apply()
            Toast.makeText(this, "Saved $n strokes", Toast.LENGTH_SHORT).show()
        }
        removePanel(); showPanel() // keep the panel above the recorder
    }

    // ---------- main loop ----------

    private fun start() { running = true; bStart?.text = "STOP"; loop() }
    private fun stop() { running = false; handler.removeCallbacksAndMessages(null); bStart?.text = "START" }

    private fun grab(cb: (Bitmap?) -> Unit) {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val bmp = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                    ?.copy(Bitmap.Config.ARGB_8888, false)
                r.hardwareBuffer.close()
                cb(bmp)
            }
            override fun onFailure(errorCode: Int) { cb(null) }
        })
    }

    private fun loop() {
        if (!running) return
        grab { bmp ->
            if (bmp == null) { next(); return@grab }
            val iconOn = buffIconRed(bmp) > 0.15f
            recognizer.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { handle(it.text, iconOn) }
                .addOnFailureListener { next() }
        }
    }

    /** Share of strongly red pixels around the PW buff icon slot. */
    private fun buffIconRed(bmp: Bitmap): Float {
        val cx = prefs.getFloat("ix", 0.782f) * bmp.width
        val cy = prefs.getFloat("iy", 0.906f) * bmp.height
        val hw = (0.022f * bmp.width).toInt()
        val hh = (0.04f * bmp.height).toInt()
        val x0 = (cx - hw).toInt().coerceIn(0, bmp.width - 1)
        val y0 = (cy - hh).toInt().coerceIn(0, bmp.height - 1)
        val w = (2 * hw).coerceAtMost(bmp.width - x0)
        val h = (2 * hh).coerceAtMost(bmp.height - y0)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, x0, y0, w, h)
        var n = 0
        for (p in px) {
            val r = Color.red(p); val g = Color.green(p); val bl = Color.blue(p)
            if (r > 150 && r - g > 90 && r - bl > 90) n++
        }
        return n.toFloat() / px.size
    }

    /** TEST button: shows what the app currently sees. */
    private fun test() {
        grab { bmp ->
            if (bmp == null) { Toast.makeText(this, "Screenshot failed", Toast.LENGTH_SHORT).show(); return@grab }
            val red = buffIconRed(bmp)
            recognizer.process(InputImage.fromBitmap(bmp, 0)).addOnSuccessListener { t ->
                val n = t.text.lowercase().filter { it.isLetter() }
                Toast.makeText(this,
                    "Buff icon red ${(red * 100).toInt()}% (${if (red > 0.15f) "BUFF ON" else "no buff"}) | " +
                    "Power Up text: ${"powerup" in n} | Destiny Box: ${"destinybox" in n}",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun next() { if (running) handler.postDelayed({ loop() }, 1100) }

    private fun handle(text: String, iconOn: Boolean) {
        if (!running) return
        val norm = text.lowercase().filter { it.isLetter() }
        val now = System.currentTimeMillis()
        val useIcon = prefs.getBoolean("iconOn", true)
        if ("powerup" in norm) {
            if (now > beepAfter) {
                ToneGenerator(AudioManager.STREAM_ALARM, 100).startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1500)
                beepAfter = now + 10000
            }
            if (useIcon) {
                holdUntil = now + 8000 // give the icon time to appear
            } else {
                val secs = prefs.getInt("buffSecs", 300)
                if (secs <= 0) {
                    stop()
                    Toast.makeText(this, "POWER UP found - stopped", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "POWER UP found - waiting $secs s", Toast.LENGTH_LONG).show()
                    bStart?.text = "WAIT"
                    handler.postDelayed({ bStart?.text = "STOP"; loop() }, secs * 1000L)
                }
                return
            }
        }
        if (useIcon && (iconOn || now < holdUntil)) { next(); return } // buff active: do nothing
        val boxSeen = "destinybox" in norm
        val always = prefs.getBoolean("always", false)
        val afterBurst = {
            if (prefs.getBoolean("macroOn", false) && Macro.exists(this)) playMacro { next() } else next()
        }
        if (boxSeen || always) burst(prefs.getInt("burst", 4), afterBurst) else afterBurst()
    }

    /** Several pick-up taps in a row, because auto-skill keeps the character busy. */
    private fun burst(n: Int, done: () -> Unit) {
        if (n <= 0 || !running) { done(); return }
        tap(prefs.getFloat("x", 0.958f) * sw(), prefs.getFloat("y", 0.725f) * sh())
        handler.postDelayed({ burst(n - 1, done) }, 300)
    }

    private fun playMacro(done: () -> Unit) {
        val g = Macro.build(this, sw(), sh())
        if (g == null) { done(); return }
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { handler.postDelayed({ done() }, 300) }
            override fun onCancelled(d: GestureDescription?) { handler.postDelayed({ done() }, 300) }
        }, null)
        if (!ok) done()
    }

    private fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
        dispatchGesture(g, null, null)
    }
}
