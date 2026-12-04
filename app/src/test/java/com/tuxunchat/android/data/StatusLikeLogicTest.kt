package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §158 F1: a like insert that fails only because the
 * (status_id, user_id) row already exists — the fast double-tap
 * racing itself — is success, not failure. Only a like whose
 * lowercased error text names a duplicate/unique violation
 * counts; anything else stays a real failure.
 */
class StatusLikeLogicTest {

    @Test
    fun duplicateLikeIsSuccess_likeWithDuplicateKeyText() {
        assertTrue(
            StatusLikeLogic.duplicateLikeIsSuccess(
                liked = true,
                rawLowercase = "duplicate key value violates unique constraint \"status_likes_pkey\""
            )
        )
    }

    @Test
    fun duplicateLikeIsSuccess_likeWithUniqueConstraintText() {
        assertTrue(
            StatusLikeLogic.duplicateLikeIsSuccess(
                liked = true,
                rawLowercase = "violates unique constraint"
            )
        )
    }

    @Test
    fun duplicateLikeIsSuccess_likeWithNetworkErrorTextIsFailure() {
        assertFalse(
            StatusLikeLogic.duplicateLikeIsSuccess(
                liked = true,
                rawLowercase = "network error: unable to resolve host"
            )
        )
    }

    @Test
    fun duplicateLikeIsSuccess_unlikeWithDuplicateTextIsFailure() {
        assertFalse(
            StatusLikeLogic.duplicateLikeIsSuccess(
                liked = false,
                rawLowercase = "duplicate key value violates unique constraint \"status_likes_pkey\""
            )
        )
    }

    @Test
    fun duplicateLikeIsSuccess_likeWithEmptyTextIsFailure() {
        assertFalse(
            StatusLikeLogic.duplicateLikeIsSuccess(
                liked = true,
                rawLowercase = ""
            )
        )
    }
}
