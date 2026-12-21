package com.example.ranhelper

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = getSharedPreferences("cfg", 0)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 48, 48, 48) }
        fun label(t: String) = TextView(this).apply { text = t; setPadding(0, 24, 0, 0) }
        fun field(v: String) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(v)
        }

        col.addView(TextView(this).apply { text = "Ran Helper"; textSize = 24f })
        col.addView(label("Pick-up icon X (0-1, fraction of screen width)"))
        val x = field(p.getFloat("x", 0.958f).toString()); col.addView(x)
        col.addView(label("Pick-up icon Y (0-1, fraction of screen height)"))
        val y = field(p.getFloat("y", 0.725f).toString()); col.addView(y)
        col.addView(label("Pick-up taps per drop"))
        val burst = field(p.getInt("burst", 4).toString()); col.addView(burst)
        col.addView(label("Fallback wait after Power Up if icon check is off (seconds, 0 = stop for good)"))
        val buff = field(p.getInt("buffSecs", 300).toString()); col.addView(buff)
        val icon = CheckBox(this).apply {
            text = "Don't pick up while the Power Up buff icon (PW) is showing"
            isChecked = p.getBoolean("iconOn", true)
        }
        col.addView(icon)
        col.addView(label("Buff icon X (fraction of width)"))
        val ix = field(p.getFloat("ix", 0.782f).toString()); col.addView(ix)
        col.addView(label("Buff icon Y (fraction of height)"))
        val iy = field(p.getFloat("iy", 0.906f).toString()); col.addView(iy)
        val always = CheckBox(this).apply {
            text = "Tap pick-up even if \"Destiny Box\" isn't detected"
            isChecked = p.getBoolean("always", false)
        }
        col.addView(always)
        val macro = CheckBox(this).apply {
            text = "Replay recorded macro between pick-ups"
            isChecked = p.getBoolean("macroOn", false)
        }
        col.addView(macro)

        col.addView(Button(this).apply {
            text = "1. Open Accessibility settings"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        col.addView(Button(this).apply {
            text = "2. Show floating bar / Start"
            setOnClickListener {
                val s = BotService.instance
                if (s == null) {
                    Toast.makeText(context, "Enable Ran Helper in Accessibility first", Toast.LENGTH_LONG).show()
                } else {
                    p.edit()
                        .putFloat("x", x.text.toString().toFloatOrNull() ?: 0.958f)
                        .putFloat("y", y.text.toString().toFloatOrNull() ?: 0.725f)
                        .putInt("burst", burst.text.toString().toIntOrNull() ?: 4)
                        .putInt("buffSecs", buff.text.toString().toIntOrNull() ?: 300)
                        .putBoolean("iconOn", icon.isChecked)
                        .putFloat("ix", ix.text.toString().toFloatOrNull() ?: 0.782f)
                        .putFloat("iy", iy.text.toString().toFloatOrNull() ?: 0.906f)
                        .putBoolean("always", always.isChecked)
                        .putBoolean("macroOn", macro.isChecked).apply()
                    s.showOverlayAndStart()
                    moveTaskToBack(true)
                }
            }
        })
        setContentView(col)
    }
}
