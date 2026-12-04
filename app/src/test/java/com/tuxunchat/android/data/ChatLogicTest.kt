package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ChatLogicTest {

    private val me = "me"
    private val peer = "peer"
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun msg(
        id: String,
        sender: String,
        recipient: String,
        ms: Long,
        type: String = MessageRow.TYPE_TEXT,
        readAt: String? = null,
        deliveredAt: String? = null,
        pending: Boolean = false,
        failed: Boolean = false
    ) = LocalMessage(
        id = id,
        senderId = sender,
        recipientId = recipient,
        msgType = type,
        ciphertext = "v1:x:y-$id",
        createdAt = ChatLogic.isoOf(ms),
        createdMs = ms,
        deliveredAt = deliveredAt,
        readAt = readAt,
        pending = pending,
        failed = failed
    )

    // ---- time parsing ----

    @Test
    fun parseIsoMs_offsetsAgree() {
        val utc = ChatLogic.parseIsoMs("2026-12-01T04:00:00.000Z")
        val plusEight = ChatLogic.parseIsoMs("2026-12-01T12:00:00.000+08:00")
        val pgStyle = ChatLogic.parseIsoMs("2026-12-01T04:00:00.123456+00:00")
        assertEquals(utc, plusEight)
        assertEquals(utc + 123, pgStyle)
        assertEquals(0L, ChatLogic.parseIsoMs(null))
        assertEquals(0L, ChatLogic.parseIsoMs("not a date"))
    }

    // ---- row merge ----

    @Test
    fun mergeRow_receiptsNeverGoBackwards() {
        val local = msg("m1", peer, me, 1000, readAt = "2026-12-01T01:00:00Z")
        val staleRow = MessageRow(
            id = "m1", senderId = peer, recipientId = me,
            ciphertext = "v1:x:y-m1", createdAt = ChatLogic.isoOf(1000)
        )
        val merged = ChatLogic.mergeRow(local, staleRow)
        assertEquals("2026-12-01T01:00:00Z", merged.readAt)

        val freshRow = staleRow.copy(deliveredAt = "2026-12-01T00:30:00Z")
        val merged2 = ChatLogic.mergeRow(local.copy(readAt = null), freshRow)
        assertEquals("2026-12-01T00:30:00Z", merged2.deliveredAt)
    }

    @Test
    fun mergeRow_clearsPendingAndFailed() {
        val local = msg("m1", me, peer, 1000, pending = false, failed = true)
        val row = MessageRow(
            id = "m1", senderId = me, recipientId = peer,
            ciphertext = "v1:x:y-m1", createdAt = ChatLogic.isoOf(1000)
        )
        val merged = ChatLogic.mergeRow(local, row)
        assertTrue(!merged.pending && !merged.failed)
    }

    // ---- bubble state machine ----

    @Test
    fun bubbleState_machine() {
        assertEquals(
            BubbleState.SENDING,
            ChatLogic.bubbleState(msg("1", me, peer, 1, pending = true), me)
        )
        assertEquals(
            BubbleState.FAILED,
            ChatLogic.bubbleState(msg("2", me, peer, 1, failed = true), me)
        )
        assertEquals(
            BubbleState.SENT,
            ChatLogic.bubbleState(msg("3", me, peer, 1), me)
        )
        assertEquals(
            BubbleState.READ,
            ChatLogic.bubbleState(msg("4", me, peer, 1, readAt = "t"), me)
        )
        assertNull(ChatLogic.bubbleState(msg("5", peer, me, 1), me))
    }

    // ---- unread ----

    @Test
    fun unread_countsIncomingOnly() {
        val messages = listOf(
            msg("1", peer, me, 1),
            msg("2", peer, me, 2, readAt = "t"),
            msg("3", me, peer, 3),
            msg("4", peer, me, 4)
        )
        assertEquals(2, ChatLogic.totalUnread(messages, me))
        assertEquals(2, ChatLogic.unreadFor(messages, me, peer))
        assertEquals(0, ChatLogic.unreadFor(messages, me, "someone-else"))
    }

    // ---- do-not-disturb badge & voice detection (§11) ----

    @Test
    fun unreadBadge_leavesOutMutedConversations() {
        val messages = listOf(
            msg("1", peer, me, 1),
            msg("2", peer, me, 2),
            msg("3", "other", me, 3)
        )
        // Nothing muted: badge == total.
        assertEquals(3, ChatLogic.totalUnreadBadge(messages, me, emptyMap()))
        // Peer muted: their two unread drop out of the badge, the total
        // itself is untouched (the row still counts them).
        val states = mapOf(peer to ConvState(muted = true))
        assertEquals(1, ChatLogic.totalUnreadBadge(messages, me, states))
        assertEquals(3, ChatLogic.totalUnread(messages, me))
        // Everything muted: badge is zero.
        val allMuted = mapOf(
            peer to ConvState(muted = true),
            "other" to ConvState(muted = true)
        )
        assertEquals(0, ChatLogic.totalUnreadBadge(messages, me, allMuted))
    }

    @Test
    fun unreadBadge_leavesOutTempRoomRows() {
        // §62 F1: a temp-room row is unread in the ordinary sense
        // (no readAt) but must never reach the nav badge — the
        // ordinary list excludes it and the room row shows no
        // count, so a badge share could never be reconciled.
        val ordinary = msg("o1", peer, me, 1)
        val temp = msg("t1", peer, me, 2).copy(tempId = "room-1")
        assertEquals(2, ChatLogic.totalUnread(listOf(ordinary, temp), me))
        assertEquals(1, ChatLogic.totalUnreadBadge(listOf(ordinary, temp), me, emptyMap()))
        assertEquals(0, ChatLogic.totalUnreadBadge(listOf(temp), me, emptyMap()))
    }

    // ---- mark as unread (§99.1) ----

    @Test
    fun markedUnread_badgesOneOnTopOfRealUnread() {
        // All read: the flag alone badges 1.
        val read = listOf(msg("1", peer, me, 100, readAt = "t"))
        val states = mapOf(peer to ConvState(markedUnread = true))
        val convs = ChatLogic.buildConversations(read, me, states)
        assertEquals(1, convs.size)
        assertEquals(1, convs[0].unread)
        // The raw unread count itself is untouched by the flag.
        assertEquals(0, ChatLogic.totalUnread(read, me))
        // Real unread wins: 3 unread stays 3, not 4.
        val three = listOf(
            msg("1", peer, me, 100),
            msg("2", peer, me, 200),
            msg("3", peer, me, 300)
        )
        assertEquals(3, ChatLogic.buildConversations(three, me, states)[0].unread)
        // Self-chat never badges, flag or not.
        val self = listOf(msg("s1", me, me, 100))
        val selfStates = mapOf(me to ConvState(markedUnread = true))
        assertEquals(0, ChatLogic.buildConversations(self, me, selfStates)[0].unread)
        // A notice-only conversation can be marked unread too.
        val notice = mapOf(peer to ConvState(friendNoticeMs = 500, markedUnread = true))
        assertEquals(1, ChatLogic.buildConversations(emptyList(), me, notice)[0].unread)
    }

    @Test
    fun markedUnread_badgeCountsOnceAndRespectsMuteAndVisibility() {
        val read = listOf(msg("1", peer, me, 100, readAt = "t"))
        val states = mapOf(peer to ConvState(markedUnread = true))
        // No real unread: the badge gains exactly 1.
        assertEquals(1, ChatLogic.totalUnreadBadge(read, me, states))
        // Real unread present: counted once, not once more for the flag.
        val unread = listOf(msg("1", peer, me, 100))
        assertEquals(1, ChatLogic.totalUnreadBadge(unread, me, states))
        // Muted: left out of the badge, like real unread.
        val muted = mapOf(peer to ConvState(markedUnread = true, muted = true))
        assertEquals(0, ChatLogic.totalUnreadBadge(read, me, muted))
        // No visible message (deleted conversation): no badge share.
        val hidden = mapOf(peer to ConvState(markedUnread = true, hiddenUntilMs = 500))
        assertEquals(0, ChatLogic.totalUnreadBadge(read, me, hidden))
    }

    @Test
    fun voiceDetection_byCiphertextPrefix() {
        val voice = msg("v", peer, me, 1, type = MessageRow.TYPE_IMAGE)
            .copy(ciphertext = "aud1:AAAA:BBBB:me/peer/v.bin:5")
        assertTrue(voice.isVoice())
        assertTrue(!voice.isImage())
        val image = msg("i", peer, me, 1, type = MessageRow.TYPE_IMAGE)
            .copy(ciphertext = "img1:AAAA:BBBB:me/peer/i.bin")
        assertTrue(image.isImage())
        assertTrue(!image.isVoice())
        val text = msg("t", peer, me, 1)
        assertTrue(!text.isVoice() && !text.isImage())
    }

    // ---- conversations ----

    @Test
    fun conversations_groupSortAndUnread() {
        val messages = listOf(
            msg("a1", peer, me, 100),
            msg("a2", me, peer, 300),
            msg("b1", "other", me, 200)
        )
        val convs = ChatLogic.buildConversations(messages, me, emptyMap())
        assertEquals(2, convs.size)
        assertEquals(peer, convs[0].peerId) // newest last message first
        assertEquals("a2", convs[0].lastMessage.id)
        assertEquals(1, convs[0].unread)
        assertEquals("other", convs[1].peerId)
    }

    @Test
    fun conversations_pinnedFirst() {
        val messages = listOf(
            msg("a1", peer, me, 100),
            msg("b1", "other", me, 900)
        )
        val states = mapOf(peer to ConvState(pinned = true))
        val convs = ChatLogic.buildConversations(messages, me, states)
        assertEquals(peer, convs[0].peerId)
        assertTrue(convs[0].pinned)
    }

    // ---- friend-establishment notice (§28.8) ----

    @Test
    fun conversations_friendNoticeCreatesEmptyConversation() {
        val states = mapOf(peer to ConvState(friendNoticeMs = 500))
        val convs = ChatLogic.buildConversations(emptyList(), me, states)
        assertEquals(1, convs.size)
        assertEquals(peer, convs[0].peerId)
        assertTrue(convs[0].lastMessage.isFriendNotice())
        assertEquals(500L, convs[0].lastMessage.createdMs)
        // The notice never counts as unread.
        assertEquals(0, convs[0].unread)
    }

    @Test
    fun conversations_friendNoticeSortsByEstablishmentTime() {
        val messages = listOf(msg("b1", "other", me, 200))
        val states = mapOf(peer to ConvState(friendNoticeMs = 900))
        val convs = ChatLogic.buildConversations(messages, me, states)
        assertEquals(peer, convs[0].peerId) // notice at 900 is newest
        assertEquals("other", convs[1].peerId)
    }

    @Test
    fun conversations_friendNoticeStaysHiddenAfterDelete() {
        // Deleted after establishment: the hide stamp wins.
        val hidden = mapOf(
            peer to ConvState(friendNoticeMs = 500, hiddenUntilMs = 800)
        )
        assertTrue(ChatLogic.buildConversations(emptyList(), me, hidden).isEmpty())
        // Re-established after the delete: a new event resurfaces it.
        val reborn = mapOf(
            peer to ConvState(friendNoticeMs = 900, hiddenUntilMs = 800)
        )
        assertEquals(
            1, ChatLogic.buildConversations(emptyList(), me, reborn).size
        )
    }

    @Test
    fun conversations_friendNoticeYieldsToRealMessages() {
        val messages = listOf(msg("a1", peer, me, 100))
        val states = mapOf(peer to ConvState(friendNoticeMs = 900))
        val convs = ChatLogic.buildConversations(messages, me, states)
        assertEquals(1, convs.size)
        assertEquals("a1", convs[0].lastMessage.id)
    }

    // ---- two-way wipe notice in the conversation list (§142 F1) ----

    @Test
    fun conversations_wipeNoticeCreatesRow() {
        // No friend notice at all (pre-§28.8 friendship): the row
        // still exists, and its preview is the wipe line, not a
        // vanished conversation.
        val states = mapOf(peer to ConvState(wipeNoticeMs = 700))
        val convs = ChatLogic.buildConversations(emptyList(), me, states)
        assertEquals(1, convs.size)
        assertEquals(peer, convs[0].peerId)
        assertTrue(convs[0].lastMessage.isWipeNotice())
        assertEquals(700L, convs[0].lastMessage.createdMs)
        // The wipe notice never counts as unread.
        assertEquals(0, convs[0].unread)
    }

    @Test
    fun conversations_wipeNoticeBeatsFriendNotice() {
        // The wipe is always later than the establishment, so the
        // wipe line wins — never the stale "你们已是好友" preview
        // at the old establishment time.
        val states = mapOf(
            peer to ConvState(friendNoticeMs = 500, wipeNoticeMs = 700)
        )
        val convs = ChatLogic.buildConversations(emptyList(), me, states)
        assertEquals(1, convs.size)
        assertTrue(convs[0].lastMessage.isWipeNotice())
        assertFalse(convs[0].lastMessage.isFriendNotice())
        assertEquals(700L, convs[0].lastMessage.createdMs)
    }

    @Test
    fun conversations_wipeNoticeSortsByWipeTime() {
        val messages = listOf(msg("b1", "other", me, 200))
        val states = mapOf(peer to ConvState(wipeNoticeMs = 900))
        val convs = ChatLogic.buildConversations(messages, me, states)
        assertEquals(peer, convs[0].peerId) // wipe at 900 is newest
        assertEquals("other", convs[1].peerId)
    }

    @Test
    fun conversations_wipeNoticeStaysHiddenAfterDelete() {
        // Deleted after the wipe: the hide stamp wins.
        val hidden = mapOf(
            peer to ConvState(wipeNoticeMs = 500, hiddenUntilMs = 800)
        )
        assertTrue(ChatLogic.buildConversations(emptyList(), me, hidden).isEmpty())
        // A later wipe resurfaces it.
        val reborn = mapOf(
            peer to ConvState(wipeNoticeMs = 900, hiddenUntilMs = 800)
        )
        assertEquals(
            1, ChatLogic.buildConversations(emptyList(), me, reborn).size
        )
    }

    @Test
    fun conversations_wipeNoticeYieldsToRealMessages() {
        // A message sent after the wipe is the real summary — the
        // wipe line stays inside the timeline, not in the list.
        val messages = listOf(msg("a1", peer, me, 1000))
        val states = mapOf(peer to ConvState(wipeNoticeMs = 900))
        val convs = ChatLogic.buildConversations(messages, me, states)
        assertEquals(1, convs.size)
        assertEquals("a1", convs[0].lastMessage.id)
    }

    @Test
    fun conversations_wipeNoticeMarkedUnread() {
        val states = mapOf(
            peer to ConvState(wipeNoticeMs = 700, markedUnread = true)
        )
        assertEquals(
            1, ChatLogic.buildConversations(emptyList(), me, states)[0].unread
        )
    }

    @Test
    fun friendEstablish_firstObservationIsBaselineOnly() {
        assertTrue(
            FriendEstablishLogic.newlyEstablished(null, setOf("a", "b")).isEmpty()
        )
    }

    @Test
    fun friendEstablish_diffAndReAdd() {
        assertEquals(
            setOf("b"),
            FriendEstablishLogic.newlyEstablished(setOf("a"), setOf("a", "b"))
        )
        // Removed then re-added: established again.
        assertEquals(
            setOf("a"),
            FriendEstablishLogic.newlyEstablished(emptySet(), setOf("a"))
        )
        // No change: nobody is new.
        assertTrue(
            FriendEstablishLogic.newlyEstablished(setOf("a"), setOf("a")).isEmpty()
        )
    }

    @Test
    fun conversations_hiddenUntilNewerArrives() {
        val old = listOf(msg("a1", peer, me, 100))
        val states = mapOf(peer to ConvState(hiddenUntilMs = 500))
        assertTrue(ChatLogic.buildConversations(old, me, states).isEmpty())

        val withNewer = old + msg("a2", peer, me, 800)
        val convs = ChatLogic.buildConversations(withNewer, me, states)
        assertEquals(1, convs.size)
        assertEquals("a2", convs[0].lastMessage.id)
    }

    // ---- timeline ----

    @Test
    fun timeline_separatorsOnFirstGapAndDayChange() {
        val day1Morning = ChatLogic.parseIsoMs("2026-12-01T09:00:00+08:00")
        val day1Later = ChatLogic.parseIsoMs("2026-12-01T09:03:00+08:00")
        val day1Gap = ChatLogic.parseIsoMs("2026-12-01T10:00:00+08:00")
        val day2 = ChatLogic.parseIsoMs("2026-12-02T08:00:00+08:00")
        val messages = listOf(
            msg("1", peer, me, day1Morning),
            msg("2", me, peer, day1Later),
            msg("3", peer, me, day1Gap),
            msg("4", me, peer, day2)
        )
        val items = ChatLogic.buildTimeline(messages, zone, day2)
        val separators = items.filterIsInstance<ChatLogic.TimelineItem.Separator>()
        // first message, the >5min gap, and the day change: 3 separators;
        // the 3-minute gap gets none.
        assertEquals(3, separators.size)
        // "now" is day 2, so day-1 separators carry the 昨天 prefix.
        assertEquals("昨天 09:00", separators[0].label)
        assertEquals("昨天 10:00", separators[1].label)
        assertEquals("08:00", separators[2].label)
        assertEquals(7, items.size)
    }

    @Test
    fun timeline_yesterdayLabel() {
        val yesterday = ChatLogic.parseIsoMs("2026-11-30T21:30:00+08:00")
        val now = ChatLogic.parseIsoMs("2026-12-01T09:00:00+08:00")
        val items = ChatLogic.buildTimeline(listOf(msg("1", peer, me, yesterday)), zone, now)
        val separator = items.first() as ChatLogic.TimelineItem.Separator
        assertEquals("昨天 21:30", separator.label)
    }

    @Test
    fun listTimeLabel_variants() {
        val now = ChatLogic.parseIsoMs("2026-12-01T15:00:00+08:00")
        assertEquals(
            "09:05",
            ChatLogic.listTimeLabel(ChatLogic.parseIsoMs("2026-12-01T09:05:00+08:00"), zone, now)
        )
        assertEquals(
            "昨天",
            ChatLogic.listTimeLabel(ChatLogic.parseIsoMs("2026-11-30T23:00:00+08:00"), zone, now)
        )
        assertEquals(
            "11月5日",
            ChatLogic.listTimeLabel(ChatLogic.parseIsoMs("2026-11-05T10:00:00+08:00"), zone, now)
        )
        assertEquals(
            "2025/3/2",
            ChatLogic.listTimeLabel(ChatLogic.parseIsoMs("2025-03-02T10:00:00+08:00"), zone, now)
        )
        assertEquals("", ChatLogic.listTimeLabel(0, zone, now))
    }

    @Test
    fun listTimeLabel_weekdayWithinLastWeek() {
        // now = Tuesday 2026-12-01; 2026-11-27 is the Friday before.
        val now = ChatLogic.parseIsoMs("2026-12-01T15:00:00+08:00")
        assertEquals(
            "星期五",
            ChatLogic.listTimeLabel(ChatLogic.parseIsoMs("2026-11-27T10:00:00+08:00"), zone, now)
        )
        // 2026-11-25 (Wednesday, 6 days back) still gets a weekday.
        assertEquals(
            "星期三",
            ChatLogic.listTimeLabel(ChatLogic.parseIsoMs("2026-11-25T10:00:00+08:00"), zone, now)
        )
        // 2026-11-24 is 7 days back: back to a plain date.
        assertEquals(
            "11月24日",
            ChatLogic.listTimeLabel(ChatLogic.parseIsoMs("2026-11-24T10:00:00+08:00"), zone, now)
        )
    }

    @Test
    fun listTimeLabel_englishLabelsStayEnglish() {
        // W3 (§33.5): with the English resource labels injected, no
        // Chinese may leak into an English UI.
        val en = ChatLogic.TimeLabels(
            yesterday = "Yesterday",
            weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
            monthDayPattern = "MMM d HH:mm",
            fullPattern = "MMM d, yyyy HH:mm",
            monthDayShortPattern = "MMM d"
        )
        val now = ChatLogic.parseIsoMs("2026-12-01T15:00:00+08:00")
        assertEquals(
            "Yesterday",
            ChatLogic.listTimeLabel(
                ChatLogic.parseIsoMs("2026-11-30T23:00:00+08:00"), zone, now, en
            )
        )
        assertEquals(
            "Fri",
            ChatLogic.listTimeLabel(
                ChatLogic.parseIsoMs("2026-11-27T10:00:00+08:00"), zone, now, en
            )
        )
        assertEquals(
            "Nov 5",
            ChatLogic.listTimeLabel(
                ChatLogic.parseIsoMs("2026-11-05T10:00:00+08:00"), zone, now, en
            )
        )
    }

    @Test
    fun separatorLabel_weekdayWithinLastWeek() {
        val now = ChatLogic.parseIsoMs("2026-12-01T15:00:00+08:00")
        assertEquals(
            "星期五 10:30",
            ChatLogic.separatorLabel(
                ChatLogic.parseIsoMs("2026-11-27T10:30:00+08:00"), zone, now
            )
        )
        // Older than a week keeps the month-day form.
        assertEquals(
            "11月5日 10:30",
            ChatLogic.separatorLabel(
                ChatLogic.parseIsoMs("2026-11-05T10:30:00+08:00"), zone, now
            )
        )
    }

    // ---- media classification (§13.1): video/voice/image are mutually exclusive ----

    @Test
    fun mediaKinds_areMutuallyExclusive() {
        val base = msg("m", me, peer, 1_000)
        val video = base.copy(
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = "vid1:bn:kw:me/peer/v.mp4.bin:12:me/peer/v.thumb.bin"
        )
        assertTrue(video.isVideo())
        assertTrue(!video.isImage())
        assertTrue(!video.isVoice())

        val forwardedVideo = video.copy(
            ciphertext = "vid2:bn:kw:me/peer/v.mp4.bin:12:me/peer/v.thumb.bin"
        )
        assertTrue(forwardedVideo.isVideo())
        assertTrue(!forwardedVideo.isImage())

        val voice = base.copy(
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = "aud1:bn:kw:me/peer/a.bin:5"
        )
        assertTrue(voice.isVoice())
        assertTrue(!voice.isVideo())
        assertTrue(!voice.isImage())

        val image = base.copy(
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = "img1:bn:kw:me/peer/i.bin"
        )
        assertTrue(image.isImage())
        assertTrue(!image.isVideo())
        assertTrue(!image.isVoice())

        // A video pointer on a text row does not classify as video.
        val textRow = base.copy(
            ciphertext = "vid1:bn:kw:me/peer/v.mp4.bin:12:me/peer/v.thumb.bin"
        )
        assertTrue(!textRow.isVideo())
    }

    // ---- temp rows (§60 F4/F5) ----

    @Test
    fun tempRows_neverEnterOrdinaryConversations() {
        val ordinary = msg("t1", peer, me, 1000)
        val temp = msg("t2", peer, me, 2000).copy(tempId = "room-1")
        val convs = ChatLogic.buildConversations(
            listOf(ordinary, temp), me, emptyMap()
        )
        assertEquals(1, convs.size)
        assertEquals("t1", convs.single().lastMessage.id)
        // Only the ordinary row counts as unread — the (also
        // unread) temp row must not add to it.
        assertEquals(1, convs.single().unread)
        // A peer with ONLY temp rows has no ordinary conversation.
        val onlyTemp = ChatLogic.buildConversations(
            listOf(temp), me, emptyMap()
        )
        assertTrue(onlyTemp.isEmpty())
    }

    // ---- data rows (§147 F2b) ----

    @Test
    fun dataRows_doNotLiftConversationOrCountUnread() {
        // A peer edits an old message: the edit row is newer than
        // every real message, but the conversation must stay sorted
        // by the real last message and the edit must not count unread.
        val messages = listOf(
            msg("1", peer, me, 100),
            msg("e1", peer, me, 500)
        )
        val dataRows = setOf("e1")
        val convs = ChatLogic.buildConversations(messages, me, emptyMap(), dataRows)
        assertEquals(1, convs.size)
        assertEquals("1", convs[0].lastMessage.id)
        assertEquals(1, convs[0].unread)
        // Without the set the same rows would lift and double-count
        // — the contrast pins what the parameter is for.
        val lifted = ChatLogic.buildConversations(messages, me, emptyMap())
        assertEquals("e1", lifted[0].lastMessage.id)
        assertEquals(2, lifted[0].unread)
        // Sorting: an edit at 900 must not lift this peer above a
        // peer whose real last message is at 200.
        val twoPeers = messages + msg("2", "other", me, 200) +
            msg("e2", peer, me, 900)
        val sorted = ChatLogic.buildConversations(
            twoPeers, me, emptyMap(), setOf("e1", "e2")
        )
        assertEquals(listOf("other", peer), sorted.map { it.peerId })
    }

    @Test
    fun dataRows_onlyDataRowsYieldNoConversation() {
        val messages = listOf(msg("e1", peer, me, 500))
        assertTrue(
            ChatLogic.buildConversations(messages, me, emptyMap(), setOf("e1")).isEmpty()
        )
    }

    @Test
    fun unreadFor_skipsDataRows() {
        val messages = listOf(
            msg("1", peer, me, 100),
            msg("e1", peer, me, 500)
        )
        assertEquals(1, ChatLogic.unreadFor(messages, me, peer, setOf("e1")))
        assertEquals(2, ChatLogic.unreadFor(messages, me, peer))
    }

    @Test
    fun totalUnreadBadge_skipsDataRows() {
        val messages = listOf(
            msg("1", peer, me, 100),
            msg("e1", peer, me, 500),
            msg("2", "other", me, 200)
        )
        assertEquals(
            2,
            ChatLogic.totalUnreadBadge(messages, me, emptyMap(), setOf("e1"))
        )
        // A marked-unread conversation with only a data row has no
        // visible message — the flag alone must not badge.
        val onlyEdit = listOf(msg("e1", peer, me, 500))
        val states = mapOf(peer to ConvState(markedUnread = true))
        assertEquals(0, ChatLogic.totalUnreadBadge(onlyEdit, me, states, setOf("e1")))
        // Real unread + an edit row + the flag: counted once, not twice.
        val mixed = listOf(msg("1", peer, me, 100), msg("e1", peer, me, 500))
        assertEquals(1, ChatLogic.totalUnreadBadge(mixed, me, states, setOf("e1")))
    }

    @Test
    fun totalUnreadBadge_skipsDeletedConversationUnread() {
        // §154 F1: deleting a conversation hides its row but does
        // not mark its messages read — the old unread must not
        // keep badging, or the badge can never be reconciled
        // with anything on screen.
        val messages = listOf(
            msg("1", peer, me, 100),
            msg("2", peer, me, 200),
            msg("3", "other", me, 300)
        )
        assertEquals(3, ChatLogic.totalUnreadBadge(messages, me, emptyMap()))
        // Peer's conversation deleted after both its messages:
        // its two unread drop out, the other peer's one stays.
        val hidden = mapOf(peer to ConvState(hiddenUntilMs = 500))
        assertEquals(1, ChatLogic.totalUnreadBadge(messages, me, hidden))
        // A newer message after the delete resurfaces the row and
        // badges again — the hide moment is a floor, not a lid.
        val revived = messages + msg("4", peer, me, 600)
        assertEquals(2, ChatLogic.totalUnreadBadge(revived, me, hidden))
        // Everything deleted: badge is zero.
        val allHidden = mapOf(
            peer to ConvState(hiddenUntilMs = 500),
            "other" to ConvState(hiddenUntilMs = 500)
        )
        assertEquals(0, ChatLogic.totalUnreadBadge(messages, me, allHidden))
    }

    @Test
    fun expiredTempMessage_onlyPastLocalLifetime() {
        val now = ChatLogic.TEMP_LOCAL_LIFE_MS + 10_000L
        val old = msg("t3", peer, me, 5_000).copy(tempId = "room-1")
        assertTrue(ChatLogic.isExpiredTempMessage(old, now))
        val young = msg("t4", peer, me, now - 1_000).copy(tempId = "room-1")
        assertTrue(!ChatLogic.isExpiredTempMessage(young, now))
        val ordinaryOld = msg("t5", peer, me, 5_000)
        assertTrue(!ChatLogic.isExpiredTempMessage(ordinaryOld, now))
    }
}
