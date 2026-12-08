package app.bubblekeys

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.speech.SpeechRecognizer
import android.widget.Toast
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo

class BubbleIme : InputMethodService(), KeyboardView.Listener {

    private var view: KeyboardView? = null
    private var root: View? = null
    private var glass: View? = null
    private var emoji: EmojiPanel? = null
    private val dictation by lazy { Dictation(this, voice) }
    private var voicePrefix = ""          // a space, when the words land right after other text
    private var voiceCaps = false         // the field wants a capital here
    private var sound: BloopSound? = null

    private var page = Page.LETTERS
    private var shift = Shift.OFF
    private var lastShiftTap = 0L

    override fun onCreate() {
        super.onCreate()
        sound = BloopSound(this)
        Thread { Emojis.groups(this) }.start()   // read and check the emoji list before the first tap on the emoji key
    }

    override fun onDestroy() {
        sound?.release(); sound = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val kb = KeyboardView(this, this).also { view = it }
        glass = kb.glass
        val panel = EmojiPanel(this, kb, emojiListener).also { emoji = it; it.visibility = View.GONE }
        // the cached resting keyboard sits behind; the keyboard view on top shades only what moves;
        // the emoji panel takes the keys' place when open
        return android.widget.FrameLayout(this).apply {
            glass?.let { addView(it, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
            addView(kb, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(panel, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }.also { root = it }
    }

    /** Swap the keys for the emoji panel and back. The keys stay laid out (INVISIBLE) so heights hold. */
    private fun showEmoji(on: Boolean) {
        val panel = emoji ?: return
        if (on) panel.open()
        panel.visibility = if (on) View.VISIBLE else View.GONE
        view?.visibility = if (on) View.INVISIBLE else View.VISIBLE
        glass?.visibility = if (on) View.INVISIBLE else View.VISIBLE
    }

    private val emojiListener = object : EmojiPanel.Listener {
        override fun onEmoji(e: String) {
            currentInputConnection?.commitText(e, 1)
            if (shift == Shift.ONE) shift = Shift.OFF
            autoCaps(); refresh()
        }
        override fun onKey(def: KeyDef) = this@BubbleIme.onKey(def)
        override fun onPressFeedback(def: KeyDef) = this@BubbleIme.onPressFeedback(def)
    }

    /** Landscape extract mode would hide the app behind a plain text box. */
    override fun onEvaluateFullscreenMode() = false

    override fun onFinishInputView(finishingInput: Boolean) {
        dictation.cancel()
        super.onFinishInputView(finishingInput)
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        dictation.cancel()
        page = when (info.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME -> Page.SYMBOLS
            else -> Page.LETTERS
        }
        shift = Shift.OFF
        showEmoji(false)
        autoCaps()
        refresh()
        view?.refreshBackground()
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (autoCaps()) refresh()
    }

    /** The keys sit below a transparent band; only the keys cover the app and take touches. */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val v = view ?: return
        val r = root ?: return
        if (!r.isShown) return   // the keys may be hidden behind the emoji panel; the frame holding both is what shows
        val loc = IntArray(2)
        r.getLocationInWindow(loc)
        val top = loc[1] + v.headroom
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(0, top, r.width, loc[1] + r.height - v.navInset)   // the nav strip stays the system's   // the nav strip stays the system's
    }

    // ---------------------------------------------------------------- keys

    override fun onPressFeedback(def: KeyDef) {
        if (Prefs.sound(this)) sound?.play(heavy = def.isFunction)
    }

    override fun onKey(def: KeyDef) {
        val ic = currentInputConnection ?: return
        when (def.kind) {
            Kind.CHAR -> {
                val out = if (page == Page.LETTERS && shift != Shift.OFF) def.label.uppercase() else def.label
                ic.commitText(out, 1)
                if (shift == Shift.ONE) shift = Shift.OFF
                autoCaps()
            }
            Kind.SPACE -> { ic.commitText(" ", 1); autoCaps() }
            Kind.DELETE -> {
                if (!ic.getSelectedText(0).isNullOrEmpty()) ic.commitText("", 1)
                else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)   // the editor deletes a whole emoji or surrogate pair
                autoCaps()
            }
            Kind.ENTER -> {
                val info = currentInputEditorInfo
                val action = enterAction(info)
                if (action != null) ic.performEditorAction(action) else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                autoCaps()
            }
            Kind.SHIFT -> {
                val now = SystemClock.uptimeMillis()
                shift = when {
                    shift == Shift.LOCK -> Shift.OFF
                    // a double tap locks capitals, whatever the first tap did (auto-capitals may have
                    // already turned shift on, so the first tap turned it off)
                    now - lastShiftTap < 350 -> Shift.LOCK
                    shift == Shift.ONE -> Shift.OFF
                    else -> Shift.ONE
                }
                lastShiftTap = now
            }
            Kind.SYMBOLS -> page = Page.SYMBOLS
            Kind.LETTERS -> { showEmoji(false); page = Page.LETTERS; autoCaps() }
            Kind.EMOJI -> { showEmoji(true); return }
            Kind.MIC -> { toggleDictation(); return }
        }
        refresh()
    }

    /** Turn on a single capital at the start of a sentence, where the field asks for it. Returns true if it changed. */
    private fun autoCaps(): Boolean {
        if (shift == Shift.LOCK) return false
        val info = currentInputEditorInfo ?: return false
        val wanted = if (info.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
            (currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0) != 0
        ) Shift.ONE else Shift.OFF
        if (wanted == shift) return false
        shift = wanted
        return true
    }

    /** Holding the emoji key opens Bubble Keys' own page (background, keyboard settings). */
    override fun onLongPress(def: KeyDef): Boolean {
        if (def.kind != Kind.EMOJI) return false
        startActivity(Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    // ---------------------------------------------------------------- voice

    private fun toggleDictation() {
        if (dictation.active) { dictation.stop(); return }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // a keyboard cannot show the permission prompt itself; the app asks, then steps back out of the way
            startActivity(Intent(this, SetupActivity::class.java).setAction(SetupActivity.ASK_MIC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (!dictation.available()) {
            Toast.makeText(this, "Voice typing isn't available on this phone", Toast.LENGTH_SHORT).show()
            return
        }
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1, 0)
        voicePrefix = if (before.isNullOrEmpty() || before.last().isWhitespace()) "" else " "
        voiceCaps = shift != Shift.OFF
        view?.listening = true
        dictation.start()
    }

    private fun spoken(text: String): String {
        val t = if (voiceCaps) text.replaceFirstChar { it.titlecase() } else text
        return voicePrefix + t
    }

    private val voice = object : Dictation.Callbacks {
        override fun onPartial(text: String) { currentInputConnection?.setComposingText(spoken(text), 1) }
        override fun onFinal(text: String) {
            currentInputConnection?.commitText(spoken(text), 1)
            if (shift == Shift.ONE) shift = Shift.OFF
        }
        override fun onLevel(rmsDb: Float) { view?.voiceLevel(rmsDb) }
        override fun onStopped(error: Int?) {
            currentInputConnection?.finishComposingText()   // keep whatever was heard before an error
            view?.listening = false
            if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                Toast.makeText(this@BubbleIme, "Voice typing needs a connection", Toast.LENGTH_SHORT).show()
            autoCaps(); refresh()
        }
    }

    private fun enterAction(info: EditorInfo?): Int? {
        info ?: return null
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return null
        return when (val a = info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_UNSPECIFIED -> null
            else -> a
        }
    }

    private fun enterLabel(): KeyLabel = when (enterAction(currentInputEditorInfo)) {
        EditorInfo.IME_ACTION_SEARCH -> KeyLabel.Icon(Icons.Glyph.SEARCH)
        EditorInfo.IME_ACTION_SEND -> KeyLabel.Icon(Icons.Glyph.SEND)
        EditorInfo.IME_ACTION_GO -> KeyLabel.Text("Go")
        EditorInfo.IME_ACTION_NEXT -> KeyLabel.Text("Next")
        EditorInfo.IME_ACTION_DONE -> KeyLabel.Text("Done")
        EditorInfo.IME_ACTION_PREVIOUS -> KeyLabel.Text("Prev")
        else -> KeyLabel.Icon(Icons.Glyph.ENTER)
    }

    private fun refresh() {
        view?.configure(page, shift, enterLabel())
    }
}
