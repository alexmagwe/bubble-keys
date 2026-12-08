package app.bubblekeys

import android.content.Context
import android.graphics.Paint

/**
 * The emoji the panel offers: Unicode's own list (assets/emoji.txt, built from emoji-test.txt 16.0,
 * fully-qualified, no skin-tone variants), less any this phone's font cannot draw. Plus the owner's recents.
 */
object Emojis {
    class Group(val name: String, val tab: String, val items: List<String>)

    private val TABS = mapOf(
        "Smileys & Emotion" to "😀", "People & Body" to "👋", "Animals & Nature" to "🐻", "Food & Drink" to "🍔",
        "Travel & Places" to "🚗", "Activities" to "⚽", "Objects" to "💡", "Symbols" to "🔣", "Flags" to "🏳️",
    )
    const val RECENT_TAB = "🕘"
    private const val MAX_RECENT = 27

    @Volatile private var groups: List<Group>? = null

    /** Read and filter once per process; the IME warms this on a background thread at start. */
    fun groups(c: Context): List<Group> = groups ?: synchronized(this) { groups ?: load(c).also { groups = it } }

    private fun load(c: Context): List<Group> {
        val paint = Paint()
        return c.assets.open("emoji.txt").bufferedReader().readLines().mapNotNull { line ->
            val (name, list) = line.split('\t', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            val items = list.split(' ').filter { it.isNotEmpty() && paint.hasGlyph(it) }
            if (items.isEmpty()) null else Group(name, TABS[name] ?: items.first(), items)
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("bubble", Context.MODE_PRIVATE)

    fun recents(c: Context): List<String> =
        prefs(c).getString("emoji_recent", "")!!.split(' ').filter { it.isNotEmpty() }

    fun remember(c: Context, e: String) {
        val list = (listOf(e) + recents(c).filter { it != e }).take(MAX_RECENT)
        prefs(c).edit().putString("emoji_recent", list.joinToString(" ")).apply()
    }
}
