package com.tuxunchat.android.util

import android.content.Context
import java.io.File

/**
 * Last-crash recorder (design card §17.1). The guard never swallows
 * a crash: it writes one small record (time + exception summary) to
 * a private file and hands the crash to the previous default
 * handler, so the system behaviour is unchanged. On the next cold
 * start the main UI reads the record once, shows a one-line notice
 * and clears it — the user learns something went wrong instead of
 * staring at a silent restart loop, and the record doubles as the
 * first clue when a crash gets reported.
 */
object CrashGuard {

    private const val FILE_NAME = "last_crash.txt"

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(appContext.filesDir, FILE_NAME).writeText(
                    "${System.currentTimeMillis()}\n" +
                        "${error.javaClass.name}: ${error.message ?: ""}"
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The stored crash summary, or null; the record is deleted either way. */
    fun consume(context: Context): String? {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull()
        runCatching { file.delete() }
        return text?.lineSequence()?.drop(1)?.joinToString("\n")?.takeIf { it.isNotBlank() }
    }
}
