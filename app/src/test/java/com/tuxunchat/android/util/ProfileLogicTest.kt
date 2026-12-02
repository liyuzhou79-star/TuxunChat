package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileLogicTest {

    // ---- bio rules (§23.3) ----

    @Test
    fun bio_trimsAndAccepts() {
        val result = BioRules.validate("  爱下棋，也爱写代码  ")
        assertTrue(result is BioRules.Result.Ok)
        assertEquals("爱下棋，也爱写代码", (result as BioRules.Result.Ok).value)
    }

    @Test
    fun bio_emptyClearsToNull() {
        val blank = BioRules.validate("   ")
        assertTrue(blank is BioRules.Result.Ok)
        assertEquals(null, (blank as BioRules.Result.Ok).value)
        val empty = BioRules.validate("")
        assertTrue(empty is BioRules.Result.Ok)
        assertEquals(null, (empty as BioRules.Result.Ok).value)
    }

    @Test
    fun bio_lengthBoundaries() {
        val sixty = "a".repeat(BioRules.MAX_LENGTH)
        val sixtyOne = "a".repeat(BioRules.MAX_LENGTH + 1)
        assertTrue(BioRules.validate(sixty) is BioRules.Result.Ok)
        assertTrue(BioRules.validate(sixtyOne) is BioRules.Result.Error)
        // Surrounding whitespace is trimmed before counting.
        assertTrue(
            BioRules.validate("  $sixty  ") is BioRules.Result.Ok
        )
        assertEquals(60, BioRules.count("  $sixty "))
    }

    @Test
    fun bio_keepsInnerNewlines() {
        val result = BioRules.validate("第一行\n第二行")
        assertTrue(result is BioRules.Result.Ok)
        assertEquals("第一行\n第二行", (result as BioRules.Result.Ok).value)
    }

    // ---- display name rules ----

    @Test
    fun displayName_trimsAndAccepts() {
        val result = DisplayNameRules.validate("  小明  ")
        assertTrue(result is DisplayNameRules.Result.Ok)
        assertEquals("小明", (result as DisplayNameRules.Result.Ok).name)
    }

    @Test
    fun displayName_rejectsEmptyAndBlank() {
        assertTrue(DisplayNameRules.validate("") is DisplayNameRules.Result.Error)
        assertTrue(DisplayNameRules.validate("   ") is DisplayNameRules.Result.Error)
    }

    @Test
    fun displayName_lengthBoundaries() {
        val twenty = "a".repeat(20)
        val twentyOne = "a".repeat(21)
        assertTrue(DisplayNameRules.validate(twenty) is DisplayNameRules.Result.Ok)
        assertTrue(DisplayNameRules.validate(twentyOne) is DisplayNameRules.Result.Error)
        // CJK chars count as one char each.
        assertTrue(
            DisplayNameRules.validate("龙".repeat(20)) is DisplayNameRules.Result.Ok
        )
        assertTrue(
            DisplayNameRules.validate("x") is DisplayNameRules.Result.Ok
        )
    }

    @Test
    fun displayName_rejectsNewlines() {
        assertTrue(DisplayNameRules.validate("a\nb") is DisplayNameRules.Result.Error)
    }

    // ---- avatar / cover path conventions ----

    @Test
    fun avatarPath_livesUnderOwnFolder() {
        val path = ProfileMediaPaths.avatarPath("user-1", 1700000000000L)
        assertEquals("user-1/avatar-1700000000000.jpg", path)
        assertTrue(ProfileMediaPaths.isAvatarFileOf(path, "user-1"))
    }

    @Test
    fun avatarPath_uniquePerUpload() {
        val a = ProfileMediaPaths.avatarPath("user-1", 1000L)
        val b = ProfileMediaPaths.avatarPath("user-1", 1001L)
        assertTrue(a != b)
    }

    @Test
    fun isAvatarFileOf_rejectsForeignAndNonAvatar() {
        assertFalse(
            ProfileMediaPaths.isAvatarFileOf("user-2/avatar-1.jpg", "user-1")
        )
        assertFalse(
            ProfileMediaPaths.isAvatarFileOf("user-1/cover.jpg", "user-1")
        )
        assertFalse(
            ProfileMediaPaths.isAvatarFileOf("user-1/moment-photo.jpg", "user-1")
        )
        assertFalse(ProfileMediaPaths.isAvatarFileOf(null, "user-1"))
    }

    @Test
    fun coverPath_isFixed() {
        assertEquals("user-1/cover.jpg", ProfileMediaPaths.coverPath("user-1"))
        assertEquals(
            ProfileMediaPaths.coverPath("user-1"),
            ProfileMediaPaths.coverPath("user-1")
        )
    }

    // ---- EXIF orientation mapping ----

    @Test
    fun exif_normalAndUnknownAreUpright() {
        assertTrue(ExifOrientation.isUpright(1))
        assertTrue(ExifOrientation.isUpright(0))
        assertTrue(ExifOrientation.isUpright(99))
        assertEquals(
            ExifOrientation.Transform(0, false, false),
            ExifOrientation.transformFor(1)
        )
    }

    @Test
    fun exif_rotations() {
        assertEquals(
            ExifOrientation.Transform(90, false, false),
            ExifOrientation.transformFor(6)
        )
        assertEquals(
            ExifOrientation.Transform(180, false, false),
            ExifOrientation.transformFor(3)
        )
        assertEquals(
            ExifOrientation.Transform(270, false, false),
            ExifOrientation.transformFor(8)
        )
    }

    @Test
    fun exif_flipsAndTransposes() {
        assertEquals(
            ExifOrientation.Transform(0, true, false),
            ExifOrientation.transformFor(2)
        )
        assertEquals(
            ExifOrientation.Transform(0, false, true),
            ExifOrientation.transformFor(4)
        )
        assertEquals(
            ExifOrientation.Transform(90, true, false),
            ExifOrientation.transformFor(5)
        )
        assertEquals(
            ExifOrientation.Transform(270, true, false),
            ExifOrientation.transformFor(7)
        )
    }

    // ---- notification rules ----

    private fun notify(
        foreground: Boolean = false,
        openPeer: String? = null,
        sender: String = "peer-1",
        recipient: String = "me",
        me: String? = "me",
        read: Boolean = false,
        createdMs: Long = 1_000_000L,
        nowMs: Long = 1_000_000L + 30_000L,
        enabled: Boolean = true,
        granted: Boolean = true
    ): Boolean = NotifyRules.shouldNotify(
        appInForeground = foreground,
        openPeerId = openPeer,
        senderId = sender,
        recipientId = recipient,
        myId = me,
        alreadyRead = read,
        createdMs = createdMs,
        nowMs = nowMs,
        notificationsEnabled = enabled,
        permissionGranted = granted
    )

    @Test
    fun notify_backgroundIncoming_fires() {
        assertTrue(notify())
    }

    @Test
    fun notify_foregroundOtherChat_fires() {
        assertTrue(notify(foreground = true, openPeer = "someone-else"))
    }

    @Test
    fun notify_foregroundSameChat_suppressed() {
        assertFalse(notify(foreground = true, openPeer = "peer-1"))
    }

    @Test
    fun notify_backgroundSameChatOpen_fires() {
        // The chat page is composed but the app is backgrounded:
        // the user cannot see the message, so it must notify.
        assertTrue(notify(foreground = false, openPeer = "peer-1"))
    }

    @Test
    fun notify_switchOffOrNoPermission_suppressed() {
        assertFalse(notify(enabled = false))
        assertFalse(notify(granted = false))
    }

    @Test
    fun notify_ownEchoReadAndStale_suppressed() {
        assertFalse(notify(sender = "me"))
        assertFalse(notify(read = true))
        assertFalse(notify(nowMs = 1_000_000L + NotifyRules.FRESH_WINDOW_MS + 1))
        assertFalse(notify(recipient = "someone-else"))
        assertFalse(notify(me = null))
    }

    @Test
    fun notify_textNeverContainsContent() {
        assertEquals("发来一条消息", NotifyRules.BODY_TEXT)
        assertEquals("阿龙", NotifyRules.titleFor("阿龙"))
        // §28.7: the nameless floor is the neutral 未知用户， never a
        // role word that reads as a real name.
        assertEquals("未知用户", NotifyRules.titleFor(null))
        assertEquals("未知用户", NotifyRules.titleFor("  "))
    }

    // ---- do-not-disturb (design card §11.4) ----

    @Test
    fun notify_mutedConversation_suppressed() {
        assertFalse(
            NotifyRules.shouldNotify(
                appInForeground = false,
                openPeerId = null,
                senderId = "peer-1",
                recipientId = "me",
                myId = "me",
                alreadyRead = false,
                createdMs = 1_000_000L,
                nowMs = 1_000_000L + 30_000L,
                notificationsEnabled = true,
                permissionGranted = true,
                conversationMuted = true
            )
        )
    }

    // ---- strong reminders (§76.1) ----

    private fun notifyStrong(
        muted: Boolean = false,
        quiet: Boolean = false,
        strong: Boolean = true,
        enabled: Boolean = true,
        granted: Boolean = true,
        inCall: Boolean = false,
        foreground: Boolean = false,
        openPeer: String? = null
    ): Boolean = NotifyRules.shouldNotify(
        appInForeground = foreground,
        openPeerId = openPeer,
        senderId = "peer-1",
        recipientId = "me",
        myId = "me",
        alreadyRead = false,
        createdMs = 1_000_000L,
        nowMs = 1_000_000L + 30_000L,
        notificationsEnabled = enabled,
        permissionGranted = granted,
        conversationMuted = muted,
        quietHoursActive = quiet,
        inCall = inCall,
        strongReminder = strong
    )

    @Test
    fun strong_breaksMuteAndQuietHours() {
        assertTrue(notifyStrong(muted = true))
        assertTrue(notifyStrong(quiet = true))
        assertTrue(notifyStrong(muted = true, quiet = true))
        // Without the strong flag the same states stay silent.
        assertFalse(notifyStrong(muted = true, strong = false))
        assertFalse(notifyStrong(quiet = true, strong = false))
    }

    @Test
    fun strong_keepsTheHardGates() {
        // Master switch, permission, the in-call hold and the
        // on-screen conversation still suppress even a strong
        // reminder (§76.1: it breaks soft suppressions only).
        assertFalse(notifyStrong(enabled = false))
        assertFalse(notifyStrong(granted = false))
        assertFalse(notifyStrong(inCall = true))
        assertFalse(notifyStrong(foreground = true, openPeer = "peer-1"))
    }

    // ---- group notifications (design card §11.5) ----

    private fun notifyGroup(
        foreground: Boolean = false,
        openGroup: String? = null,
        group: String = "g1",
        sender: String = "peer-1",
        me: String? = "me",
        createdMs: Long = 1_000_000L,
        nowMs: Long = 1_000_000L + 30_000L,
        enabled: Boolean = true,
        granted: Boolean = true,
        muted: Boolean = false,
        quiet: Boolean = false,
        mentions: Boolean = false,
        inCall: Boolean = false
    ): Boolean = NotifyRules.shouldNotifyGroup(
        appInForeground = foreground,
        openGroupId = openGroup,
        groupId = group,
        senderId = sender,
        myId = me,
        createdMs = createdMs,
        nowMs = nowMs,
        notificationsEnabled = enabled,
        permissionGranted = granted,
        groupMuted = muted,
        quietHoursActive = quiet,
        mentionsMe = mentions,
        inCall = inCall
    )

    @Test
    fun notifyGroup_backgroundIncoming_fires() {
        assertTrue(notifyGroup())
        assertTrue(notifyGroup(foreground = true, openGroup = "other-group"))
        assertTrue(notifyGroup(foreground = false, openGroup = "g1"))
    }

    @Test
    fun notifyGroup_foregroundSameGroup_suppressed() {
        assertFalse(notifyGroup(foreground = true, openGroup = "g1"))
    }

    @Test
    fun notifyGroup_mutedOwnStaleAndSwitches_suppressed() {
        assertFalse(notifyGroup(muted = true))
        assertFalse(notifyGroup(sender = "me"))
        assertFalse(notifyGroup(me = null))
        assertFalse(notifyGroup(enabled = false))
        assertFalse(notifyGroup(granted = false))
        assertFalse(notifyGroup(nowMs = 1_000_000L + NotifyRules.FRESH_WINDOW_MS + 1))
    }

    @Test
    fun notifyGroup_mentionBreaksMute_butNothingElseDoes() {
        // §53 F5: muted + this row @-mentions me -> fires.
        assertTrue(notifyGroup(muted = true, mentions = true))
        // Muted + no mention -> still suppressed.
        assertFalse(notifyGroup(muted = true, mentions = false))
        // The exception breaks mute ONLY: quiet hours stay above it.
        assertFalse(notifyGroup(muted = true, mentions = true, quiet = true))
        // And the master switch / permission stay above it too.
        assertFalse(notifyGroup(muted = true, mentions = true, enabled = false))
        assertFalse(notifyGroup(muted = true, mentions = true, granted = false))
        // A mention changes nothing for an unmuted group.
        assertTrue(notifyGroup(muted = false, mentions = true))
    }

    @Test
    fun notifyGroup_textNamesGroupAndSender_only() {
        assertEquals("周末群", NotifyRules.groupTitleFor("周末群"))
        assertEquals("群聊", NotifyRules.groupTitleFor(null))
        assertEquals("群聊", NotifyRules.groupTitleFor("  "))
        assertEquals("阿龙 发来一条消息", NotifyRules.groupBodyFor("阿龙"))
        assertEquals("未知用户 发来一条消息", NotifyRules.groupBodyFor(null))
    }

    @Test
    fun pat_trimsAndAccepts() {
        val result = PatRules.validate("  的肩膀  ")
        assertTrue(result is PatRules.Result.Ok)
        assertEquals("的肩膀", (result as PatRules.Result.Ok).value)
    }

    @Test
    fun pat_emptyClearsToNull() {
        val blank = PatRules.validate("   ")
        assertTrue(blank is PatRules.Result.Ok)
        assertEquals(null, (blank as PatRules.Result.Ok).value)
    }

    @Test
    fun pat_lengthBoundaries() {
        val sixteen = "a".repeat(PatRules.MAX_LENGTH)
        val seventeen = "a".repeat(PatRules.MAX_LENGTH + 1)
        assertTrue(PatRules.validate(sixteen) is PatRules.Result.Ok)
        assertTrue(PatRules.validate(seventeen) is PatRules.Result.Error)
        assertEquals(16, PatRules.count("  $sixteen "))
    }

    @Test
    fun pat_rejectsNewlines() {
        assertTrue(PatRules.validate("第一行\n第二行") is PatRules.Result.Error)
    }

    // ---- quiet hours (§31.3.1) ----

    @Test
    fun quietHours_windowInsideOutside() {
        // Same-day window 09:00–18:00.
        assertTrue(NotifyRules.inQuietHours(9, 9, 18))
        assertTrue(NotifyRules.inQuietHours(12, 9, 18))
        assertFalse(NotifyRules.inQuietHours(18, 9, 18))
        assertFalse(NotifyRules.inQuietHours(8, 9, 18))
    }

    @Test
    fun quietHours_wrapsMidnight() {
        // Default 23:00–07:00: late night and early morning inside.
        assertTrue(NotifyRules.inQuietHours(23, 23, 7))
        assertTrue(NotifyRules.inQuietHours(0, 23, 7))
        assertTrue(NotifyRules.inQuietHours(6, 23, 7))
        assertFalse(NotifyRules.inQuietHours(7, 23, 7))
        assertFalse(NotifyRules.inQuietHours(12, 23, 7))
        assertFalse(NotifyRules.inQuietHours(22, 23, 7))
    }

    @Test
    fun quietHours_emptyWindow_neverQuiet() {
        assertFalse(NotifyRules.inQuietHours(10, 10, 10))
        assertFalse(NotifyRules.inQuietHours(0, 0, 0))
    }

    @Test
    fun quietHours_blocksBothNotifyPaths() {
        assertFalse(
            NotifyRules.shouldNotify(
                appInForeground = false, openPeerId = null,
                senderId = "peer-1", recipientId = "me", myId = "me",
                alreadyRead = false, createdMs = 1_000_000L,
                nowMs = 1_000_000L + 30_000L, notificationsEnabled = true,
                permissionGranted = true, quietHoursActive = true
            )
        )
        assertFalse(
            NotifyRules.shouldNotifyGroup(
                appInForeground = false, openGroupId = null, groupId = "g1",
                senderId = "peer-1", myId = "me", createdMs = 1_000_000L,
                nowMs = 1_000_000L + 30_000L, notificationsEnabled = true,
                permissionGranted = true, quietHoursActive = true
            )
        )
    }

    // ---- in-call suppression (§71 F3) ----

    @Test
    fun notify_inCall_suppressedEvenWhenEverythingElseFires() {
        // The exact case that would otherwise pop: background,
        // fresh, unread, everything allowed.
        assertFalse(
            NotifyRules.shouldNotify(
                appInForeground = false, openPeerId = null,
                senderId = "peer-1", recipientId = "me", myId = "me",
                alreadyRead = false, createdMs = 1_000_000L,
                nowMs = 1_000_000L + 30_000L, notificationsEnabled = true,
                permissionGranted = true, inCall = true
            )
        )
        // Control: the same inputs without a call still fire.
        assertTrue(notify())
    }

    @Test
    fun notifyGroup_inCall_suppressedAndMentionDoesNotPierce() {
        assertFalse(notifyGroup(inCall = true))
        // §71 F3: the @-mention exception breaks mute, never the
        // call gate — nothing pops over the call page.
        assertFalse(notifyGroup(muted = true, mentions = true, inCall = true))
        assertFalse(notifyGroup(mentions = true, inCall = true))
    }
}
