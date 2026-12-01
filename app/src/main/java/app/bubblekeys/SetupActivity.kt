package app.bubblekeys

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("bubble", Context.MODE_PRIVATE)
    fun sound(c: Context) = p(c).getBoolean("sound", true)
    fun setSound(c: Context, on: Boolean) = p(c).edit().putBoolean("sound", on).apply()
}

/** Turn the keyboard on, pick it, and try it. */
class SetupActivity : Activity() {
    private lateinit var enableBtn: Button
    private lateinit var pickBtn: Button

    private val imm get() = getSystemService(InputMethodManager::class.java)
    private val myId get() = ComponentName(this, BubbleIme::class.java).flattenToShortString()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density

        fun pill(text: String, onClick: () -> Unit) = Button(this).apply {
            this.text = text; isAllCaps = false; textSize = 16f; setTextColor(Color.rgb(230, 246, 255))
            background = GradientDrawable().apply {
                cornerRadius = 26 * dp; setColor(Color.argb(70, 60, 140, 230)); setStroke((1 * dp).toInt(), Color.argb(150, 170, 225, 255))
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, (54 * dp).toInt()).apply { topMargin = (14 * dp).toInt() }
        }

        enableBtn = pill("1  Turn on Bubble Keys") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        pickBtn = pill("2  Switch to Bubble Keys") { imm.showInputMethodPicker() }

        val sound = Switch(this).apply {
            text = "Bubble sound"; textSize = 16f; setTextColor(Color.rgb(200, 228, 250))
            isChecked = Prefs.sound(this@SetupActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setSound(this@SetupActivity, on) }
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = (26 * dp).toInt() }
        }

        val tryIt = EditText(this).apply {
            hint = "Type here"; setHintTextColor(Color.argb(120, 200, 228, 250)); setTextColor(Color.WHITE); textSize = 18f
            background = GradientDrawable().apply { cornerRadius = 16 * dp; setColor(Color.argb(40, 120, 190, 255)) }
            val pad = (16 * dp).toInt(); setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = (26 * dp).toInt() }
        }

        val title = TextView(this).apply {
            text = "Bubble Keys"; textSize = 30f; setTextColor(Color.WHITE); gravity = Gravity.START
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * dp).toInt(); setPadding(pad, (56 * dp).toInt(), pad, pad)
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(12, 29, 49), Color.rgb(4, 10, 19)))
            addView(title); addView(enableBtn); addView(pickBtn); addView(sound); addView(tryIt)
        })
    }

    override fun onResume() { super.onResume(); refresh() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) refresh() }

    /** Only the step still to do is shown. */
    private fun refresh() {
        val enabled = imm.enabledInputMethodList.any { it.id == myId }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) == myId
        enableBtn.visibility = if (enabled) View.GONE else View.VISIBLE
        pickBtn.visibility = if (enabled && !current) View.VISIBLE else View.GONE
    }
}
