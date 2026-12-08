package app.bubblekeys

enum class Kind { CHAR, SHIFT, DELETE, SYMBOLS, LETTERS, SPACE, ENTER, SWITCH_IME, EMOJI }

data class KeyDef(val label: String, val kind: Kind = Kind.CHAR, val width: Float = 1f) {
    val isFunction get() = kind != Kind.CHAR
}

/** [inset]: the row is narrower than the full width and centred, using the ten-key unit (like "asdf…"). */
data class RowDef(val heightDp: Float, val keys: List<KeyDef>, val inset: Boolean = false)

enum class Page { LETTERS, SYMBOLS }

object Layouts {
    private fun chars(s: String) = s.map { KeyDef(it.toString()) }

    private val numberRow = RowDef(42f, chars("1234567890"))

    private fun bottomRow(page: Page, offerSwitch: Boolean): RowDef {
        val toggle = if (page == Page.LETTERS) KeyDef("?123", Kind.SYMBOLS, 1.45f) else KeyDef("ABC", Kind.LETTERS, 1.45f)
        val keys = buildList {
            add(toggle)
            if (offerSwitch) add(KeyDef("globe", Kind.SWITCH_IME))
            add(KeyDef("emoji", Kind.EMOJI))
            add(KeyDef(","))
            add(KeyDef("space", Kind.SPACE, if (offerSwitch) 2.9f else 3.9f))
            add(KeyDef("."))
            add(KeyDef("enter", Kind.ENTER, 1.45f))
        }
        return RowDef(56f, keys)
    }

    fun rows(page: Page, offerSwitch: Boolean): List<RowDef> = when (page) {
        Page.LETTERS -> listOf(
            numberRow,
            RowDef(56f, chars("qwertyuiop")),
            RowDef(56f, chars("asdfghjkl"), inset = true),
            RowDef(56f, listOf(KeyDef("shift", Kind.SHIFT, 1.45f)) + chars("zxcvbnm") + KeyDef("delete", Kind.DELETE, 1.45f)),
            bottomRow(page, offerSwitch),
        )
        Page.SYMBOLS -> listOf(
            numberRow,
            RowDef(56f, chars("@#$%&-+()/")),
            RowDef(56f, chars("*\"':;!?_="), inset = true),
            RowDef(56f, chars("<>{}[]^\\~") + KeyDef("delete", Kind.DELETE, 1.45f)),
            bottomRow(page, offerSwitch),
        )
    }
}
