package com.tuxunchat.android.data

/**
 * Pure feed logic for Moments. The server enforces the same rules
 * with RLS (see schema-v2.sql); this mirror exists so the UI can
 * reason locally (and so the rules are unit-testable): a moment is
 * visible to me when I wrote it or when its author is an accepted
 * friend of mine.
 */
object MomentsLogic {

    /** Authors whose moments I may see: me plus accepted friends. */
    fun visibleAuthorIds(myId: String, friendships: List<Friendship>): Set<String> {
        val out = mutableSetOf(myId)
        for (row in friendships) {
            if (row.status == Friendship.STATUS_ACCEPTED) {
                out.add(row.otherId(myId))
            }
        }
        return out
    }

    /**
     * Visibility of one author's moments to me: the friendship
     * rule, narrowed by the per-friend Moments permissions
     * (§29.4) — the author may have blocked me, or I may have
     * chosen not to see them. Own moments always pass.
     */
    fun canSeeMoment(myId: String, authorId: String, friendships: List<Friendship>): Boolean {
        if (authorId == myId) return true
        val row = friendships.firstOrNull {
            it.status == Friendship.STATUS_ACCEPTED && it.otherId(myId) == authorId
        } ?: return false
        return FriendPermissions.canView(myId, authorId, row)
    }

    /**
     * One moment's full visibility to me (§128.2): the permission
     * gate above, plus the author's own time range (§59.7) — the
     * exact two layers the feed applies (buildFeed + the
     * repository's range filter). Own moments always pass. An
     * unreadable author range (null) degrades to "all", the feed's
     * fail-soft shape.
     */
    fun isVisibleToMe(
        myId: String,
        authorId: String,
        createdMs: Long,
        friendships: List<Friendship>,
        authorRange: String?,
        nowMs: Long
    ): Boolean {
        if (!canSeeMoment(myId, authorId, friendships)) return false
        if (authorId == myId) return true
        return MomentsRangeLogic.visible(createdMs, authorRange, nowMs)
    }

    /**
     * The newest moment I may actually see (§128.2): [moments]
     * arrives newest-first (the repository orders it that way), so
     * the first row passing both gates is the answer — the one the
     * Discover dot and the entry-row avatar must describe, instead
     * of the raw newest row the feed itself would hide.
     */
    fun newestVisible(
        myId: String,
        friendships: List<Friendship>,
        moments: List<Moment>,
        profiles: Map<String, Profile>,
        nowMs: Long
    ): Moment? = moments.firstOrNull {
        isVisibleToMe(
            myId,
            it.authorId,
            ChatLogic.parseIsoMs(it.createdAt),
            friendships,
            profiles[it.authorId]?.momentsRange,
            nowMs
        )
    }

    /**
     * Every profile id the feed needs names for (§28.7): moment
     * authors AND everyone who liked or commented. The feed used to
     * fetch authors only, so a liker who had never posted rendered
     * as the generic fallback word until they happened to author a
     * moment of their own — the fetch set is the fix, decided here
     * as pure logic so it is unit-testable.
     */
    fun feedActorIds(
        moments: List<Moment>,
        likes: List<MomentLike>,
        comments: List<MomentComment>
    ): Set<String> {
        val out = mutableSetOf<String>()
        moments.forEach { out.add(it.authorId) }
        likes.forEach { out.add(it.userId) }
        comments.forEach { out.add(it.authorId) }
        return out
    }

    /** Newest first; rows with unparseable timestamps sink to the end. */
    fun sortFeed(moments: List<Moment>): List<Moment> =
        moments.sortedByDescending { ChatLogic.parseIsoMs(it.createdAt) }

    /** One feed card: the moment plus its likes and comments, pre-grouped. */
    data class FeedItem(
        val moment: Moment,
        val likes: List<MomentLike>,
        val comments: List<MomentComment>,
        val likedByMe: Boolean
    ) {
        val likeCount: Int get() = likes.size
        val commentCount: Int get() = comments.size
    }

    /**
     * Assembles the feed: sorts moments newest-first, drops any the
     * viewer may not see (defence in depth on top of RLS), and groups
     * likes/comments under their moment, comments oldest-first.
     */
    fun buildFeed(
        myId: String,
        friendships: List<Friendship>,
        moments: List<Moment>,
        likes: List<MomentLike>,
        comments: List<MomentComment>
    ): List<FeedItem> {
        val likesByMoment = likes.groupBy { it.momentId }
        val commentsByMoment = comments
            .sortedBy { ChatLogic.parseIsoMs(it.createdAt) }
            .groupBy { it.momentId }
        return sortFeed(moments)
            .filter { canSeeMoment(myId, it.authorId, friendships) }
            .map { moment ->
                val momentLikes = likesByMoment[moment.id].orEmpty()
                FeedItem(
                    moment = moment,
                    likes = momentLikes,
                    comments = commentsByMoment[moment.id].orEmpty(),
                    likedByMe = momentLikes.any { it.userId == myId }
                )
            }
    }

    /** True when [latestCreatedAt] is newer than what the user last saw. */
    fun hasUnseen(latestCreatedAt: String?, lastSeenMs: Long): Boolean {
        if (latestCreatedAt.isNullOrBlank()) return false
        return ChatLogic.parseIsoMs(latestCreatedAt) > lastSeenMs
    }

    // ---- interaction inbox (design card §12.5) ----

    /** One entry of the interaction inbox: somebody liked or commented on my moment. */
    data class Interaction(
        val kind: Kind,
        val actorId: String,
        val momentId: String,
        /** Snippet of my moment's body (may be empty for image-only moments). */
        val momentBody: String,
        /** The comment text for COMMENT entries; null for likes and reminders. */
        val commentBody: String?,
        val createdMs: Long,
        /**
         * True when the quoted moment is a whole-body spoiler
         * (§59.18): the inbox must mask its body snippet exactly
         * like the feed does (§70 F2) — a spoiler post's text may
         * not lie in plaintext in the interaction inbox.
         */
        val momentSpoiler: Boolean = false
    ) {
        enum class Kind { LIKE, COMMENT, REMIND }
    }

    /** Newest first; ties break by moment, then actor, so the order is stable. */
    fun sortInteractions(items: List<Interaction>): List<Interaction> =
        items.sortedWith(
            compareByDescending<Interaction> { it.createdMs }
                .thenBy { it.momentId }
                .thenBy { it.actorId }
        )

    /**
     * Assembles my interaction inbox from the likes/comments on MY
     * moments. My own likes/comments never count (I am not news to
     * myself), and interactions on moments that no longer exist drop
     * out because [myMoments] only holds live rows. Newest first.
     */
    fun buildInteractions(
        myId: String,
        myMoments: List<Moment>,
        likes: List<MomentLike>,
        comments: List<MomentComment>
    ): List<Interaction> {
        val bodies = myMoments.associate { it.id to it.body }
        val spoilers = myMoments.associate { it.id to it.spoiler }
        val out = mutableListOf<Interaction>()
        for (like in likes) {
            if (like.userId == myId) continue
            val body = bodies[like.momentId] ?: continue
            out += Interaction(
                kind = Interaction.Kind.LIKE,
                actorId = like.userId,
                momentId = like.momentId,
                momentBody = body,
                commentBody = null,
                createdMs = ChatLogic.parseIsoMs(like.createdAt),
                momentSpoiler = spoilers[like.momentId] == true
            )
        }
        for (comment in comments) {
            if (comment.authorId == myId) continue
            val body = bodies[comment.momentId] ?: continue
            out += Interaction(
                kind = Interaction.Kind.COMMENT,
                actorId = comment.authorId,
                momentId = comment.momentId,
                momentBody = body,
                commentBody = comment.body,
                createdMs = ChatLogic.parseIsoMs(comment.createdAt),
                momentSpoiler = spoilers[comment.momentId] == true
            )
        }
        return sortInteractions(out)
    }

    /**
     * "Remind you to look" entries (design card §23.1, the v2.0.0
     * leftover): moments whose author put ME on the remind list.
     * The actor is the author, the timestamp is the moment's own —
     * a reminder is news from the moment it was posted. My own
     * posts never count (I cannot remind myself), and a moment that
     * does not actually name me drops out (defence in depth on top
     * of the server-side array filter).
     */
    fun buildReminders(myId: String, remindedMoments: List<Moment>): List<Interaction> {
        val out = mutableListOf<Interaction>()
        for (moment in remindedMoments) {
            if (moment.authorId == myId) continue
            if (myId !in moment.remindUserIds) continue
            out += Interaction(
                kind = Interaction.Kind.REMIND,
                actorId = moment.authorId,
                momentId = moment.id,
                momentBody = moment.body,
                commentBody = null,
                createdMs = ChatLogic.parseIsoMs(moment.createdAt),
                momentSpoiler = moment.spoiler
            )
        }
        return sortInteractions(out)
    }

    /** How many inbox entries are newer than the local watermark. */
    fun unreadInteractions(items: List<Interaction>, lastSeenMs: Long): Int =
        items.count { it.createdMs > lastSeenMs }

    /**
     * Detects "the v2 tables are not there yet" backend errors, so the
     * UI can show the friendly upgrade state instead of a raw failure.
     * PostgREST reports a missing table as PGRST205 / a schema-cache
     * miss; Postgres itself uses 42P01 ("relation ... does not exist").
     */
    fun isSchemaMissing(errorCode: String?, errorText: String?): Boolean {
        val code = errorCode.orEmpty()
        if (code == "PGRST205" || code == "42P01") return true
        val text = errorText.orEmpty().lowercase()
        return text.contains("schema cache") ||
            text.contains("could not find the table") ||
            (text.contains("relation") && text.contains("does not exist")) ||
            text.contains("column") && text.contains("key_backup") && text.contains("does not exist")
    }

    /**
     * Detects "the table-level grants are missing" backend errors
     * (audit C4): the schemas originally shipped RLS policies only,
     * and without the grant patch (schema-v4/v5) every authenticated
     * request fails with Postgres 42501 / "permission denied". The
     * UI should say exactly that instead of a generic "try later".
     */
    fun isPermissionDenied(errorCode: String?, errorText: String?): Boolean {
        if (errorCode.orEmpty() == "42501") return true
        return errorText.orEmpty().lowercase().contains("permission denied")
    }
}
