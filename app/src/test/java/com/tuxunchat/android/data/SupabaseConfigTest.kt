package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseConfigTest {

    @Test
    fun placeholderKey_isNotConfigured() {
        assertFalse(SupabaseConfig.isKeyConfigured("PASTE_PUBLISHABLE_KEY"))
        assertFalse(SupabaseConfig.isKeyConfigured(""))
        assertFalse(SupabaseConfig.isKeyConfigured("   "))
        assertFalse(SupabaseConfig.isKeyConfigured("short"))
    }

    @Test
    fun realLookingKey_isConfigured() {
        assertTrue(SupabaseConfig.isKeyConfigured("sb_publishable_0123456789abcdef"))
        assertTrue(
            SupabaseConfig.isKeyConfigured(
                "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.fake.fake"
            )
        )
    }

    @Test
    fun url_pointsAtProject() {
        assertTrue(SupabaseConfig.URL.startsWith("https://"))
        assertTrue(SupabaseConfig.URL.contains("supabase.co"))
    }
}
