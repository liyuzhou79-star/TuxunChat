package com.tuxunchat.android.util

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri

/**
 * Incoming-call ringtone choice (design card §38). The pure half
 * decides whether the stored value may be used at all; the Android
 * half below it checks the stored URI still resolves on this
 * device and resolves the final URI to ring with.
 *
 * The one hard rule: a stored choice whose file was deleted or
 * whose grant went away degrades to the system default ringtone —
 * never to silence, never to a crash.
 */
object RingtoneLogic {

    /** Stored value normalized: null or blank means "no custom choice". */
    fun storedOrNull(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The custom URI string to play, or null for "system default":
     * the custom choice only counts when one is stored AND it still
     * resolves on this device ([storedResolvable]).
     */
    fun effectiveCustomUri(raw: String?, storedResolvable: Boolean): String? =
        storedOrNull(raw)?.takeIf { storedResolvable }

    /** True when the settings row should offer "restore default". */
    fun hasCustomChoice(raw: String?): Boolean = storedOrNull(raw) != null

    /** True when [picked] is the system picker's way of saying "default". */
    fun isDefaultUri(picked: String?, defaultUri: String?): Boolean =
        picked != null && defaultUri != null && picked == defaultUri
}

/** True when [uriString] can still be read on this device (§38.4). Never throws. */
internal fun ringtoneResolvable(context: Context, uriString: String): Boolean =
    runCatching {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "content") {
            // A deleted media file or a revoked grant both fail the
            // open; a live ringtone entry opens fine.
            context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        } else {
            RingtoneManager.getRingtone(context, uri) != null
        }
    }.getOrDefault(false)

/**
 * The URI the incoming-call page rings with (§38.4): the custom
 * choice when it is stored and still resolves, otherwise the
 * system default ringtone URI.
 */
internal fun resolveCallRingtoneUri(context: Context, storedRaw: String?): Uri? {
    val stored = RingtoneLogic.storedOrNull(storedRaw)
    val custom = RingtoneLogic.effectiveCustomUri(
        stored,
        stored != null && ringtoneResolvable(context, stored)
    )
    return custom?.let { Uri.parse(it) }
        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
}

/**
 * Display title for the settings row (§38.1): the ringtone library
 * title of a still-valid custom choice, or null when the row
 * should read "system default" (nothing stored, gone, unreadable,
 * or untitled — the name is decoration, never invented).
 */
internal fun callRingtoneTitle(context: Context, storedRaw: String?): String? {
    val stored = RingtoneLogic.storedOrNull(storedRaw) ?: return null
    if (!ringtoneResolvable(context, stored)) return null
    return runCatching {
        RingtoneManager.getRingtone(context, Uri.parse(stored))?.getTitle(context)
    }.getOrNull()?.takeIf { it.isNotBlank() }
}
