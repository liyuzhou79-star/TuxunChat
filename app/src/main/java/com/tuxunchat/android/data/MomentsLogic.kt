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

    fun canSeeMoment(myId: String, authorId: String, friendships: List<Friendship>): Boolean =
        authorId in visibleAuthorIds(myId, friendships)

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
}
