package com.tuxunchat.android.util

import android.content.Context
import com.tuxunchat.android.BuildConfig
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * Last-crash recorder (design card §17.1, upgraded §19.1). The
 * guard never swallows a crash: it writes one record (time, app
 * version, thread, exception chain and the top stack frames) to a
 * private file and hands the crash to the previous default handler,
 * so the system behaviour is unchanged.
 *
 * The record is NOT deleted when the cold-start notice shows it —
 * it stays until the next crash overwrites it or the user clears it
 * on the About page （上次崩溃记录）, where it can also be copied
 * out verbatim. A crash report without a stack trace is guesswork;
 * this record is what turns the next report into a diagnosis.
 */
object CrashGuard {

    private const val FILE_NAME = "last_crash.txt"
    private const val SHOWN_FILE_NAME = "crash_notice_shown.txt"
    private const val BG_FILE_NAME = "background_errors.txt"
    private const val MAX_STACK_FRAMES = 60
    private const val BG_FILE_CAP = 6000

    fun install(context: Context) {
        val appContext = context.applicationContext
        this.appContext = appContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(appContext.filesDir, FILE_NAME).writeText(
                    formatRecord(
                        error = error,
                        versionName = BuildConfig.VERSION_NAME,
                        threadName = thread.name,
                        epochMs = System.currentTimeMillis()
                    )
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /**
     * The full record text for [error]: header lines, the exception
     * chain (class + message each), then the outermost stack capped
     * at [MAX_STACK_FRAMES] frames. Pure and unit-tested.
     */
    fun formatRecord(
        error: Throwable,
        versionName: String,
        threadName: String,
        epochMs: Long
    ): String {
        val sb = StringBuilder()
        sb.append("time: ").append(isoOf(epochMs)).append('\n')
        sb.append("app: ").append(versionName).append('\n')
        sb.append("thread: ").append(threadName).append('\n')
        var current: Throwable? = error
        var first = true
        while (current != null) {
            if (!first) sb.append("Caused by: ")
            first = false
            sb.append(current.javaClass.name)
            current.message?.takeIf { it.isNotBlank() }?.let {
                sb.append(": ").append(it)
            }
            sb.append('\n')
            current = current.cause
        }
        val frames = error.stackTrace
        for (frame in frames.take(MAX_STACK_FRAMES)) {
            sb.append("  at ").append(frame.toString()).append('\n')
        }
        if (frames.size > MAX_STACK_FRAMES) {
            sb.append("  ... ").append(frames.size - MAX_STACK_FRAMES)
                .append(" more frames\n")
        }
        return sb.toString()
    }

    /** The stored crash record, or null. Reading never deletes it. */
    fun peek(context: Context): String? {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        return text.trim().takeIf { it.isNotBlank() }
    }

    /** Deletes the stored record (the About page's clear button). */
    fun clear(context: Context) {
        runCatching {
            val dir = context.applicationContext.filesDir
            File(dir, FILE_NAME).delete()
            File(dir, SHOWN_FILE_NAME).delete()
        }
    }

    // ---- notice-once bookkeeping (§27.4) ----

    /**
     * A record's identity for notice purposes: its `time:` line.
     * Every real crash carries a distinct timestamp, so two records
     * with the same fingerprint are the same crash. Pure.
     */
    fun fingerprintOf(record: String): String {
        val time = record.lineSequence()
            .firstOrNull { it.startsWith("time: ") }
            ?.removePrefix("time: ")?.trim()
        return time?.takeIf { it.isNotEmpty() }
            ?: "hash:" + record.hashCode()
    }

    /**
     * The cold-start notice shows a record at most once, ever:
     * no record — never; a record whose fingerprint was already
     * shown — never again (restart, account switch and re-login
     * included); a fresh record — once. Pure and unit-tested.
     */
    fun shouldShowNotice(record: String?, shownFingerprint: String?): Boolean {
        if (record.isNullOrBlank()) return false
        return fingerprintOf(record) != shownFingerprint
    }

    /** The fingerprint of the record the notice already showed, if any. */
    fun shownFingerprint(context: Context): String? {
        val file = File(context.applicationContext.filesDir, SHOWN_FILE_NAME)
        if (!file.exists()) return null
        return runCatching { file.readText() }.getOrNull()
            ?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** Persists that [record]'s notice has been shown (called at display time). */
    fun markNoticeShown(context: Context, record: String) {
        runCatching {
            File(context.applicationContext.filesDir, SHOWN_FILE_NAME)
                .writeText(fingerprintOf(record))
        }
    }

    // ---- background errors are diagnostics, not crashes (§27.2) ----

    @Volatile
    private var appContext: Context? = null

    /**
     * Coroutine exception handler for the repositories' background
     * scopes. An exception a background coroutine delivers here was
     * CAUGHT — the process did not die — so it must never become
     * the "last crash" record or its cold-start popup. It is kept
     * as diagnostics in a separate capped file instead. Only what
     * reaches the default uncaught-exception handler (installed in
     * [install]) counts as a crash.
     */
    val backgroundHandler = CoroutineExceptionHandler { _, error ->
        val context = appContext ?: return@CoroutineExceptionHandler
        runCatching {
            val file = File(context.filesDir, BG_FILE_NAME)
            val previous = if (file.exists()) {
                runCatching { file.readText() }.getOrDefault("")
            } else {
                ""
            }
            val entry = formatRecord(
                error = error,
                versionName = BuildConfig.VERSION_NAME,
                threadName = Thread.currentThread().name,
                epochMs = System.currentTimeMillis()
            )
            val combined = previous + "\n" + entry
            file.writeText(combined.takeLast(BG_FILE_CAP))
        }
    }

    private fun isoOf(epochMs: Long): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
            Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        )
}
