package com.example.ranhelper

import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** One finger stroke: start time (ms from recording start) and points [x, y, t]. */
class Rec(val start: Long) { val pts = ArrayList<FloatArray>() }

class RecorderView(c: Context) : View(c) {
    val strokes = ArrayList<Rec>()
    private val active = HashMap<Int, Rec>()
    private var t0 = 0L
    private val loc = IntArray(2)
    private val paint = Paint().apply {
        color = Color.CYAN; strokeWidth = 8f; style = Paint.Style.STROKE; isAntiAlias = true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val now = SystemClock.uptimeMillis()
        if (t0 == 0L) t0 = now
        val t = (now - t0).toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val r = Rec(t.toLong())
                r.pts.add(floatArrayOf(e.getRawX(i), e.getRawY(i), t))
                active[e.getPointerId(i)] = r
                strokes.add(r)
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount)
                active[e.getPointerId(i)]?.pts?.add(floatArrayOf(e.getRawX(i), e.getRawY(i), t))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val i = e.actionIndex
                active.remove(e.getPointerId(i))?.pts?.add(floatArrayOf(e.getRawX(i), e.getRawY(i), t))
                if (e.actionMasked != MotionEvent.ACTION_POINTER_UP) active.clear()
            }
        }
        invalidate()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0x33000000)
        getLocationOnScreen(loc)
        for (r in strokes) {
            val p = Path()
            r.pts.forEachIndexed { i, f ->
                val x = f[0] - loc[0]; val y = f[1] - loc[1]
                if (i == 0) { p.moveTo(x, y); canvas.drawCircle(x, y, 14f, paint) } else p.lineTo(x, y)
            }
            canvas.drawPath(p, paint)
        }
    }

    /** Saves strokes as screen fractions so they survive different resolutions. */
    fun save(ctx: Context, w: Int, h: Int): Int {
        val arr = JSONArray()
        for (r in strokes.take(20)) {
            if (r.start > 55000 || r.pts.isEmpty()) continue
            val o = JSONObject().put("s", r.start)
            val p = JSONArray()
            val t1 = r.pts.first()[2]
            var last = -1000f
            r.pts.forEachIndexed { i, f ->
                if (i == 0 || i == r.pts.lastIndex || f[2] - last >= 40) {
                    p.put(JSONArray().put((f[0] / w).toDouble()).put((f[1] / h).toDouble()).put((f[2] - t1).toDouble()))
                    last = f[2]
                }
            }
            o.put("p", p); arr.put(o)
        }
        ctx.getSharedPreferences("cfg", 0).edit().putString("macro", arr.toString()).apply()
        return arr.length()
    }
}

object Macro {
    fun exists(ctx: Context) =
        (ctx.getSharedPreferences("cfg", 0).getString("macro", null)?.length ?: 0) > 2

    fun build(ctx: Context, w: Int, h: Int): GestureDescription? {
        val s = ctx.getSharedPreferences("cfg", 0).getString("macro", null) ?: return null
        val arr = JSONArray(s)
        if (arr.length() == 0) return null
        val b = GestureDescription.Builder()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val p = o.getJSONArray("p")
            val x0 = p.getJSONArray(0).getDouble(0).toFloat() * w
            val y0 = p.getJSONArray(0).getDouble(1).toFloat() * h
            var path = Path().apply { moveTo(x0, y0) }
            var moved = false
            for (j in 1 until p.length()) {
                val q = p.getJSONArray(j)
                val x = q.getDouble(0).toFloat() * w
                val y = q.getDouble(1).toFloat() * h
                if (abs(x - x0) > 12 || abs(y - y0) > 12) moved = true
                path.lineTo(x, y)
            }
            if (!moved) path = Path().apply { moveTo(x0, y0) } // tap or hold in place
            val start = o.getLong("s")
            val dur = p.getJSONArray(p.length() - 1).getDouble(2).toLong()
                .coerceAtMost(59000 - start).coerceAtLeast(40)
            b.addStroke(GestureDescription.StrokeDescription(path, start, dur))
        }
        return b.build()
    }
}
