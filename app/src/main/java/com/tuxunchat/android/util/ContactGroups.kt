package com.tuxunchat.android.util

import com.tuxunchat.android.data.Profile
import java.text.Collator
import java.util.Locale

/** One letter section of the contacts list. */
data class ContactGroup(
    val letter: String,
    val friends: List<Profile>
)

/**
 * Groups friends by the pinyin initial of their display name, the way
 * the contacts page shows them (A–Z sections plus a trailing "#").
 *
 * No pinyin table and no extra library: the Chinese collator
 * (Locale.CHINA, pinyin ordering both on Android/ICU and on the JVM)
 * compares Han characters by their pinyin, so bracketing a name
 * against one boundary character per initial recovers the initial.
 * Polyphonic characters follow their most common reading, which can
 * occasionally file a name under a neighbouring letter.
 *
 * Pure logic, unit-tested.
 */
object ContactGroups {

    /** Boundary characters in pinyin order: the first name whose
     *  pinyin starts with each letter sorts at or after its boundary. */
    private val BOUNDARIES: List<Pair<String, String>> = listOf(
        "A" to "阿", "B" to "巴", "C" to "擦", "D" to "搭", "E" to "婀",
        "F" to "发", "G" to "噶", "H" to "哈", "J" to "击", "K" to "喀",
        "L" to "拉", "M" to "妈", "N" to "拿", "O" to "哦", "P" to "啪",
        "Q" to "七", "R" to "然", "S" to "撒", "T" to "塌", "W" to "挖",
        "X" to "昔", "Y" to "压", "Z" to "匝"
    )

    const val FALLBACK = "#"

    /** Section letter for a display name: "A"–"Z", or "#" as fallback. */
    fun initialOf(displayName: String): String {
        val name = displayName.trim()
        if (name.isEmpty()) return FALLBACK
        val first = name.first()
        return when {
            first in 'a'..'z' -> first.uppercaseChar().toString()
            first in 'A'..'Z' -> first.toString()
            isHan(first) -> hanInitial(name)
            else -> FALLBACK
        }
    }

    private fun hanInitial(name: String): String {
        val collator = Collator.getInstance(Locale.CHINA)
        // Full scan, no early exit: a few rare boundary characters
        // carry implicit collation weights instead of their pinyin
        // weight, so the comparisons are not monotonic — the last
        // boundary the name still sorts at or after is the answer.
        var letter = FALLBACK
        for ((initial, boundary) in BOUNDARIES) {
            if (collator.compare(name, boundary) >= 0) {
                letter = initial
            }
        }
        return letter
    }

    private fun isHan(c: Char): Boolean =
        Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A

    /**
     * Groups [friends] into letter sections (A–Z in order, "#" last).
     * Inside a section, names sort by Chinese-collation order so Han
     * names follow pinyin and Latin names stay alphabetical.
     */
    fun group(friends: List<Profile>): List<ContactGroup> {
        val collator = Collator.getInstance(Locale.CHINA)
        val byName = Comparator<Profile> { a, b ->
            val byShown = collator.compare(a.shownName, b.shownName)
            if (byShown != 0) byShown else a.username.compareTo(b.username)
        }
        return friends
            .groupBy { initialOf(it.shownName) }
            .map { (letter, members) -> ContactGroup(letter, members.sortedWith(byName)) }
            .sortedWith(
                compareBy<ContactGroup> { if (it.letter == FALLBACK) 1 else 0 }
                    .thenBy { it.letter }
            )
    }

    /** Letters that actually occur, in display order (index bar). */
    fun lettersOf(groups: List<ContactGroup>): List<String> = groups.map { it.letter }
}
