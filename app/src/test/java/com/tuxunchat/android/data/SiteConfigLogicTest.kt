package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §30.6/§30.7 gate rules: who gets blocked, when the announcement
 * shows, and how the register form reacts. The doctrine being
 * pinned: a failed or missing config never blocks anyone, and a
 * maintenance page only ever blocks a CONFIRMED non-admin (the
 * U4 lesson — a flaky check must not lock the admin out).
 */
class SiteConfigLogicTest {

    private fun config(
        maintenance: Boolean = false,
        minVersion: String = "",
        registrationOpen: Boolean = true,
        inviteRequired: Boolean = true,
        announcement: String = ""
    ) = SiteConfig(
        maintenance = maintenance,
        minVersion = minVersion,
        registrationOpen = registrationOpen,
        inviteRequired = inviteRequired,
        announcement = announcement
    )

    @Test
    fun deactivatedBlocksFirst() {
        val c = config(maintenance = true, minVersion = "99.0.0")
        assertEquals(
            SiteConfigLogic.Block.DEACTIVATED,
            SiteConfigLogic.blockFor(true, c, AdminCheck.NotAdmin, "2.1.6")
        )
        assertEquals(
            SiteConfigLogic.Block.DEACTIVATED,
            SiteConfigLogic.blockFor(true, SiteConfig.DEFAULT, AdminCheck.Admin, "2.1.6")
        )
    }

    @Test
    fun maintenanceBlocksOnlyConfirmedNonAdmins() {
        val c = config(maintenance = true)
        assertEquals(
            SiteConfigLogic.Block.MAINTENANCE,
            SiteConfigLogic.blockFor(false, c, AdminCheck.NotAdmin, "2.1.6")
        )
        // The admin keeps working through maintenance…
        assertEquals(
            SiteConfigLogic.Block.NONE,
            SiteConfigLogic.blockFor(false, c, AdminCheck.Admin, "2.1.6")
        )
        // …and so does anyone whose admin check failed (U4).
        assertEquals(
            SiteConfigLogic.Block.NONE,
            SiteConfigLogic.blockFor(
                false, c, AdminCheck.Failed(AdminFailureKind.NETWORK), "2.1.6"
            )
        )
    }

    @Test
    fun forceUpdateBelowMinVersion() {
        val c = config(minVersion = "2.2.0")
        assertEquals(
            SiteConfigLogic.Block.FORCE_UPDATE,
            SiteConfigLogic.blockFor(false, c, AdminCheck.NotAdmin, "2.1.6")
        )
        assertEquals(
            SiteConfigLogic.Block.NONE,
            SiteConfigLogic.blockFor(false, c, AdminCheck.NotAdmin, "2.2.0")
        )
        assertEquals(
            SiteConfigLogic.Block.NONE,
            SiteConfigLogic.blockFor(false, c, AdminCheck.NotAdmin, "2.3.1")
        )
    }

    @Test
    fun defaultConfigBlocksNobody() {
        assertEquals(
            SiteConfigLogic.Block.NONE,
            SiteConfigLogic.blockFor(
                false, SiteConfig.DEFAULT, AdminCheck.NotAdmin, "2.1.6"
            )
        )
    }

    @Test
    fun belowMinHandlesPrefixesAndBlanks() {
        // Signature order: isBelowMin(currentVersion, minVersion).
        assertTrue(SiteConfigLogic.isBelowMin("2.1.6", "v2.2.0"))
        assertFalse(SiteConfigLogic.isBelowMin("2.1.6", ""))
        assertFalse(SiteConfigLogic.isBelowMin("2.1.6", "2.1.6"))
        assertTrue(SiteConfigLogic.isBelowMin("2.1.6", "2.1.7"))
    }

    @Test
    fun announcementVisibilityFollowsDismissalKey() {
        val c = config(announcement = "今晚八点维护")
        val key = SiteConfigLogic.announcementKey("user-1", "今晚八点维护")
        assertTrue(SiteConfigLogic.announcementVisible(c, "user-1", emptySet()))
        assertFalse(
            SiteConfigLogic.announcementVisible(c, "user-1", setOf(key))
        )
        // A changed announcement is a different key: it shows again.
        val edited = config(announcement = "今晚九点维护")
        assertTrue(
            SiteConfigLogic.announcementVisible(edited, "user-1", setOf(key))
        )
        // Another account is unaffected by this one's dismissal.
        assertTrue(SiteConfigLogic.announcementVisible(c, "user-2", setOf(key)))
        // Blank announcement never shows.
        assertFalse(
            SiteConfigLogic.announcementVisible(config(), "user-1", emptySet())
        )
    }

    @Test
    fun registrationFormRules() {
        // No config yet (load failed): today's behaviour.
        assertFalse(SiteConfigLogic.registrationBlocked(null))
        assertFalse(SiteConfigLogic.inviteOptional(null))
        assertTrue(
            SiteConfigLogic.registrationBlocked(config(registrationOpen = false))
        )
        assertFalse(SiteConfigLogic.registrationBlocked(config()))
        assertTrue(
            SiteConfigLogic.inviteOptional(config(inviteRequired = false))
        )
        assertFalse(SiteConfigLogic.inviteOptional(config()))
    }
}
