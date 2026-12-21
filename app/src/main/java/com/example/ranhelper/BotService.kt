package com.example.ranhelper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.util.Base64
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

class BotService : AccessibilityService() {

    companion object {
        var instance: BotService? = null
        const val RED_MIN = 0.06f
        const val TMPL_MAX = 38f
        // PW icon cut from the screenshot you sent, and where it sits on screen (fractions)
        const val DEFAULT_TMPL = "QkcvJTAmJRweLCEgKyMeKiMeLSUhLCIeOCIfNSMcMiUeLiQaNx8ZMhgbIS0iQEEnODorLC8vhVxh052X0ZyV0p2V0ZuV0JeQzpCG0aSR6dG55NW55b2lgE9LHycjOSkkOjcuOTUyl1pX5o+O4o+T4o+a4JGU6YWT14197sqx/vHZ+Oq01opTijYqLCkpLioiODcnNTgvlVVT7o+C6JKD4pGK7o6C6ouG16lw++ue+u+n29Ju0YtAaRoENS0vLS4jPD4nMDktlldZ6pCD54+F5JGJ9YuD6YqA5rBs99119OFz+N1w3oVLbhkEMzAwLiwkNjclMTktnFhb5IyY34+b4ZKO4IqR6Wts41UvyX8W4qsj5HEhyw4IiAoALysrKC4nMTEmMjcroERG4Xx17JJ975Ns5HldsxwO1wUG3VkT428U3Q4D7wICmg0BMTAqLDMrNDMtODYziQ0Jv0EZ7XIk1l4f8W4p6FoYzxMM60AT1RMG7wMR6QUFkQwCNy4qLTMjLzAlMzMwkAsHyk4m8HZCgAgAukgn+I5OrC0WrBkMvSURtxcNzRoPjA0COzEsJzYhMC4lLCsqjQ8IxVw8+ap97Zl69qZ/6INd7ZJ6rWI7+KOCrmE92WNFjAwEOzcuJTIhODQsKSopjA4Gu3NR68Slu2BLz1RAqR4U2Xhn57GZ9ayW2qyKtkwxixACMTIpMjYkNDUrKjAujw8Fxn5x8cTEohML7gYE6wQUymVQ/dW+x46F+9TBuCkglBAGKiwhNysqNjUwLCszkRQRy4WF9MvOsR4e/AcQ+A4cvk5B8MGwp3Bu8rerxikfoBUPMS0jMy0rODElLi8kqDAs2ERLw1FI4TU2/SMk8ywh9iYr3Cwt2DM33TM97jpBqyguLjYnLS4rOSoqMjU0bTAxtEJKqkVEq0M/rz06mT86oDw4pjw3okI5n0NDqkNRZDAyKTMlNi0vMzQrJTQ0Li4sODYwMjU1NzEyPDA1JistIyYrLB8oKyUqJikfKC0eKDUsMigqPjQw"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var running = false
    private var panel: LinearLayout? = null
    private var bStart: Button? = null
    private var recorder: RecorderView? = null
    private var holdUntil = 0L
    private var buffSeen = false
    private var locked = false // manual LOCK: treat the buff as on until UNLOCK
    private var clearCount = 0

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
        val b4 = Button(this).apply { text = "CAL"; setOnClickListener { calibrate() } }
        bStart = b1
        val b5 = Button(this).apply {
            text = if (locked) "UNLOCK" else "LOCK"
            setOnClickListener {
                locked = !locked
                text = if (locked) "UNLOCK" else "LOCK"
                Toast.makeText(this@BotService,
                    if (locked) "Locked: no pick-ups until you press UNLOCK" else "Unlocked: automatic again",
                    Toast.LENGTH_SHORT).show()
            }
        }
        val row = LinearLayout(this).apply {
            addView(b1); addView(b2); addView(b3); addView(b4); addView(b5)
            for (i in 0 until childCount) (getChildAt(i) as Button).apply { textSize = 12f; minWidth = 0; minimumWidth = 0 }
        }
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
            val iconOn = buffOn(bmp)
            recognizer.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { handle(it.text, iconOn) }
                .addOnFailureListener { next() }
        }
    }

    /** Share of pixels in the icon box that match the calibrated icon colour (or plain red if not calibrated). */
    private fun buffIconRed(bmp: Bitmap): Float {
        val cal = prefs.getBoolean("cal", false)
        val cr = prefs.getInt("cr", 0); val cg = prefs.getInt("cg", 0); val cb = prefs.getInt("cb", 0)
        val cx = prefs.getFloat("ix", 0.782f) * bmp.width
        val cy = prefs.getFloat("iy", 0.906f) * bmp.height
        val hw = (0.035f * bmp.width).toInt()
        val hh = (0.05f * bmp.height).toInt()
        val x0 = (cx - hw).toInt().coerceIn(0, bmp.width - 1)
        val y0 = (cy - hh).toInt().coerceIn(0, bmp.height - 1)
        val w = (2 * hw).coerceAtMost(bmp.width - x0)
        val h = (2 * hh).coerceAtMost(bmp.height - y0)
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, x0, y0, w, h)
        var n = 0
        for (p in px) {
            val r = Color.red(p); val g = Color.green(p); val bl = Color.blue(p)
            val hit = if (cal) abs(r - cr) + abs(g - cg) + abs(bl - cb) < 120
                      else (r > 150 && r - g > 90 && r - bl > 90)
            if (hit) n++
        }
        return n.toFloat() / px.size
    }

    /** Match share needed to call the buff ON: half of what CAL saw, or a fixed value if not calibrated. */
    private fun needFrac(): Float =
        if (prefs.getBoolean("cal", false)) maxOf(0.005f, prefs.getFloat("cfrac", 0f) * 0.5f) else RED_MIN

    private fun buffOn(bmp: Bitmap) =
        if (hasTmpl()) tmplScore(bmp) < TMPL_MAX else buffIconRed(bmp) >= needFrac()

    private fun hasTmpl() = true // a built-in icon is used until you run CAL

    /** CAL: with the PW icon showing, tap its top-left corner, then its bottom-right corner. */
    private fun calibrate() {
        if (recorder != null) return
        stop()
        grab { bmp ->
            if (bmp == null) { Toast.makeText(this, "Screenshot failed, try again", Toast.LENGTH_SHORT).show(); return@grab }
            var first: FloatArray? = null
            val v = object : View(this@BotService) {
                override fun onTouchEvent(e: MotionEvent): Boolean {
                    if (e.actionMasked == MotionEvent.ACTION_UP) {
                        val f = first
                        if (f == null) {
                            first = floatArrayOf(e.rawX, e.rawY)
                            Toast.makeText(this@BotService, "Now tap the bottom-right corner of the icon", Toast.LENGTH_SHORT).show()
                        } else {
                            saveTemplate(bmp, f[0], f[1], e.rawX, e.rawY)
                            post { try { wm.removeView(this) } catch (_: Exception) {} }
                        }
                    }
                    return true
                }
            }
            v.setBackgroundColor(0x33000000)
            wm.addView(v, WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT))
            Toast.makeText(this, "Tap the top-left corner of the PW icon", Toast.LENGTH_LONG).show()
            removePanel(); showPanel()
        }
    }

    private fun saveTemplate(bmp: Bitmap, ax: Float, ay: Float, bx: Float, by: Float) {
        val x0 = minOf(ax, bx).toInt().coerceIn(0, bmp.width - 1)
        val y0 = minOf(ay, by).toInt().coerceIn(0, bmp.height - 1)
        val x1 = maxOf(ax, bx).toInt().coerceIn(1, bmp.width)
        val y1 = maxOf(ay, by).toInt().coerceIn(1, bmp.height)
        val w = x1 - x0; val h = y1 - y0
        if (w < 12 || h < 12) {
            Toast.makeText(this, "Box too small. Press CAL and tap two opposite corners of the icon.", Toast.LENGTH_LONG).show()
            return
        }
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, x0, y0, w, h)
        val t = sample(px, w, 0, 0, w, h)
        prefs.edit().putString("tmpl", Base64.encodeToString(t, Base64.NO_WRAP))
            .putFloat("tx", x0.toFloat() / bmp.width).putFloat("ty", y0.toFloat() / bmp.height)
            .putFloat("tw", w.toFloat() / bmp.width).putFloat("th", h.toFloat() / bmp.height).apply()
        Toast.makeText(this, "Saved the icon (${w}x${h} px). Now press TEST.", Toast.LENGTH_LONG).show()
    }

    /** Shrinks a block of pixels to a 16x16 colour grid. */
    private fun sample(px: IntArray, stride: Int, x0: Int, y0: Int, w: Int, h: Int): ByteArray {
        val out = ByteArray(16 * 16 * 3)
        var k = 0
        for (cy in 0 until 16) for (cx in 0 until 16) {
            var r = 0; var g = 0; var bl = 0
            for (sy in 0..1) for (sx in 0..1) {
                val x = x0 + (((cx * 2 + sx) * w + w / 2) / 32).coerceAtMost(w - 1)
                val y = y0 + (((cy * 2 + sy) * h + h / 2) / 32).coerceAtMost(h - 1)
                val p = px[y * stride + x]
                r += Color.red(p); g += Color.green(p); bl += Color.blue(p)
            }
            out[k++] = (r / 4).toByte(); out[k++] = (g / 4).toByte(); out[k++] = (bl / 4).toByte()
        }
        return out
    }

    private fun tdiff(a: ByteArray, b: ByteArray): Float {
        var s = 0L
        for (i in a.indices) s += abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF))
        return s.toFloat() / a.size
    }

    /** Best (lowest) difference between the saved icon and anywhere in the strip around where it was saved. */
    private fun tmplScore(bmp: Bitmap): Float {
        val str = prefs.getString("tmpl", DEFAULT_TMPL) ?: return 999f
        val t = Base64.decode(str, Base64.NO_WRAP)
        val iw = (prefs.getFloat("tw", 0.0265f) * bmp.width).toInt().coerceAtLeast(12)
        val ih = (prefs.getFloat("th", 0.0494f) * bmp.height).toInt().coerceAtLeast(12)
        val tx = (prefs.getFloat("tx", 0.7689f) * bmp.width).toInt()
        val ty = (prefs.getFloat("ty", 0.8814f) * bmp.height).toInt()
        val rx0 = (tx - iw * 2).coerceAtLeast(0)
        val ry0 = (ty - ih * 3 / 4).coerceAtLeast(0)
        val rx1 = (tx + iw * 3).coerceAtMost(bmp.width)
        val ry1 = (ty + ih + ih * 3 / 4).coerceAtMost(bmp.height)
        val rw = rx1 - rx0; val rh = ry1 - ry0
        if (rw < iw || rh < ih) return 999f
        val px = IntArray(rw * rh)
        bmp.getPixels(px, 0, rw, rx0, ry0, rw, rh)
        val stepX = (iw / 16).coerceAtLeast(1); val stepY = (ih / 16).coerceAtLeast(1)
        var best = 999f
        var oy = 0
        while (oy + ih <= rh) {
            var ox = 0
            while (ox + iw <= rw) {
                val d = tdiff(sample(px, rw, ox, oy, iw, ih), t)
                if (d < best) best = d
                ox += stepX
            }
            oy += stepY
        }
        return best
    }

    /** TEST button: shows what the app currently sees. */
    private fun test() {
        grab { bmp ->
            if (bmp == null) { Toast.makeText(this, "Screenshot failed", Toast.LENGTH_SHORT).show(); return@grab }
            val on = buffOn(bmp)
            val own = if (prefs.getString("tmpl", null) == null) "built-in icon" else "your CAL icon"
            val info = "Icon score ${tmplScore(bmp).toInt()} ($own, ON when under ${TMPL_MAX.toInt()})"
            recognizer.process(InputImage.fromBitmap(bmp, 0)).addOnSuccessListener { t ->
                val n = t.text.lowercase().filter { it.isLetter() }
                Toast.makeText(this,
                    "$info: ${if (on) "BUFF ON" else "no buff"} | " +
                    "Power Up text: ${"powerup" in n} | Destiny Box: ${"destinybox" in n}",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Base delay plus a random extra, so timing isn't perfectly regular. */
    private fun jd(base: Long) = base + (0..600).random()

    private fun next() { if (running) handler.postDelayed({ loop() }, jd(1100)) }

    private fun handle(text: String, iconOn: Boolean) {
        if (!running) return
        if (locked) { next(); return }
        val norm = text.lowercase().filter { it.isLetter() }
        val now = System.currentTimeMillis()
        val useIcon = prefs.getBoolean("iconOn", true)
        if ("powerup" in norm) {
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
        if (iconOn) { buffSeen = true; clearCount = 0 }
        else if (buffSeen && ++clearCount >= 3) { buffSeen = false; clearCount = 0 }
        if (useIcon && (buffSeen || now < holdUntil)) { next(); return } // buff active: do nothing
        val boxSeen = "destinybox" in norm
        val always = prefs.getBoolean("always", false)
        val afterBurst = {
            if (prefs.getBoolean("macroOn", false) && Macro.exists(this) && !buffSeen && !locked) playMacro { next() } else next()
        }
        if (boxSeen || always) burst(prefs.getInt("burst", 4), afterBurst) else afterBurst()
    }

    /** Several pick-up taps in a row, because auto-skill keeps the character busy. */
    private fun burst(n: Int, done: () -> Unit, first: Boolean = true) {
        if (n <= 0 || !running || locked) { done(); return }
        val go = {
            tap(prefs.getFloat("x", 0.958f) * sw(), prefs.getFloat("y", 0.725f) * sh())
            handler.postDelayed({ burst(n - 1, done, false) }, jd(1100))
        }
        if (first || !prefs.getBoolean("iconOn", true)) { go(); return }
        grab { bmp ->
            if (!running) return@grab
            if (bmp == null) { done(); return@grab } // can't verify, so don't tap
            if (buffOn(bmp)) { buffSeen = true; clearCount = 0; done() } else go()
        }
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
        // small random offset and press length, like a real finger
        val path = Path().apply { moveTo(x + (-10..10).random(), y + (-10..10).random()) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, (45..95).random().toLong())).build()
        dispatchGesture(g, null, null)
    }
}
