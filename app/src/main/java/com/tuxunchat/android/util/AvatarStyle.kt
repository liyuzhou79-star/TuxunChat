package com.tuxunchat.android.util

/** Placeholder avatar look: first letter + a stable colour picked by username hash. */
object AvatarStyle {

    fun initial(displayName: String, username: String): String {
        val source = displayName.trim().ifEmpty { username.trim() }
        if (source.isEmpty()) return "?"
        return source.first().uppercaseChar().toString()
    }

    fun colorIndex(username: String, paletteSize: Int): Int {
        require(paletteSize > 0) { "palette must not be empty" }
        var hash = 0
        for (ch in username.trim().lowercase()) {
            hash = (hash * 31 + ch.code) and Int.MAX_VALUE
        }
        return hash % paletteSize
    }
}
