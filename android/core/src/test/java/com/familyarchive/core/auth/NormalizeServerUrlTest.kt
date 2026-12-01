package com.familyarchive.core.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class NormalizeServerUrlTest {
    @Test
    fun normalizeServerUrlVariants() {
        assertEquals("https://a.example/api/v1/", normalizeServerUrl(" https://a.example "))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/"))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/api/v1"))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/api/v1/"))
    }
}
