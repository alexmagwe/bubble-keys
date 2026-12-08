package app.bubblekeys

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.MediaStore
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
import android.widget.Toast

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("bubble", Context.MODE_PRIVATE)
    fun sound(c: Context) = p(c).getBoolean("sound", true)
    fun setSound(c: Context, on: Boolean) = p(c).edit().putBoolean("sound", on).apply()
}

/** Turn the keyboard on, pick it, and try it. */
class SetupActivity : Activity() {
    private lateinit var enableBtn: Button
    private lateinit var pickBtn: Button
    private lateinit var resetBgBtn: Button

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

        // Android lets no app make itself the default keyboard; this opens the page where you choose it
        // (on Samsung: Keyboard list and default)
        enableBtn = pill("Set as default keyboard") { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        pickBtn = pill("Switch to Bubble Keys now") { imm.showInputMethodPicker() }

        val chooseBg = pill("Choose background") {
            val pick = if (android.os.Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES)
            else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            @Suppress("DEPRECATION") startActivityForResult(pick.setType("image/*"), PICK_BG)
        }
        resetBgBtn = pill("Default background") { Backgrounds.clear(this); refresh() }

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
            addView(title); addView(enableBtn); addView(pickBtn); addView(chooseBg); addView(resetBgBtn); addView(sound); addView(tryIt)
        })
    }

    @Deprecated("Activity result API needs AndroidX; this app has no dependencies")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == PICK_BG && resultCode == RESULT_OK && uri != null) {
            // decoding a large photo takes a moment; keep it off the main thread
            Thread {
                val ok = Backgrounds.save(this, uri)
                runOnUiThread {
                    if (!ok) Toast.makeText(this, "Couldn't use that image", Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }.start()
        }
    }

    override fun onResume() { super.onResume(); refresh() }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (intent?.action == ASK_MIC) askMic()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ASK_MIC) askMic()
    }

    /** The keyboard's mic key sends people here: ask for the microphone, then go back to what they were typing in. */
    private fun askMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { finish(); return }
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), ASK_MIC_CODE)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != ASK_MIC_CODE) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) { finish(); return }
        // "don't ask again": only the app's settings page can turn it on now
        if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) refresh() }

    /** The settings button is always there; its label says whether Bubble Keys is already the default. */
    private fun refresh() {
        val enabled = imm.enabledInputMethodList.any { it.id == myId }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) == myId
        enableBtn.text = if (current) "Keyboard settings" else "Set as default keyboard"
        pickBtn.visibility = if (enabled && !current) View.VISIBLE else View.GONE
        resetBgBtn.visibility = if (Backgrounds.hasCustom(this)) View.VISIBLE else View.GONE
    }

    companion object {
        const val ASK_MIC = "app.bubblekeys.ASK_MIC"
        private const val PICK_BG = 7
        private const val ASK_MIC_CODE = 8
    }
}
