package com.tuxunchat.android.util

/**
 * Pinyin name matching (§59.9) with ZERO dictionary: the
 * platform ICU transliterator ("Han-Latin; Latin-ASCII") turns
 * a Chinese name into its full pinyin and initials at runtime.
 * ICU is part of Android (API 29+ covers this app's minSdk);
 * when it is unavailable the matcher silently degrades to plain
 * substring matching. Results are cached per process — a
 * contacts list is small and names repeat everywhere.
 *
 * [providerOverride] exists for JVM unit tests, which have no
 * ICU: tests inject a fake transliteration.
 */
object Pinyin {

    /** (fullPinyin, initials) for a name, both lowercase, spaces removed. */
    fun interface Provider {
        fun pinyinOf(name: String): Pair<String, String>?
    }

    @Volatile
    var providerOverride: Provider? = null

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    private val platformProvider: Provider? by lazy {
        try {
            val transliterator = android.icu.text.Transliterator.getInstance("Han-Latin; Latin-ASCII")
            Provider { name ->
                val latin = transliterator.transliterate(name) ?: return@Provider null
                val syllables = latin.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
                if (syllables.isEmpty()) {
                    null
                } else {
                    syllables.joinToString("") to syllables.joinToString("") { it.first().toString() }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun pinyinOf(name: String): Pair<String, String>? {
        cache[name]?.let { return it }
        val provider = providerOverride ?: platformProvider ?: return null
        val result = runCatching { provider.pinyinOf(name) }.getOrNull() ?: return null
        if (cache.size < 512) cache[name] = result
        return result
    }

    /**
     * True when [query] matches [name] as a substring, as full
     * pinyin, or as pinyin initials. A pure-CJK query only ever
     * takes the substring path (pinyin of it is meaningless).
     */
    fun matches(query: String, name: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        if (name.lowercase().contains(q)) return true
        if (q.any { it.code > 0x7F }) return false
        val (full, initials) = pinyinOf(name) ?: return false
        return full.contains(q) || initials.contains(q)
    }
}
