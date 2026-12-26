package com.isaac.ridelab.cyclingclaw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CyclingClawEndpointPolicyTest {
    @Test fun defaultServerAndSelfHostedHttpsAreAllowed() {
        assertNull(CyclingClawEndpointPolicy.baseProblem(CyclingClawEndpointPolicy.DEFAULT_SERVER, false))
        assertEquals("https://cyclingclaw.icu", CyclingClawEndpointPolicy.DEFAULT_SERVER)
        assertNull(CyclingClawEndpointPolicy.baseProblem("https://trainer.example.com/cyclingclaw", false))
    }

    @Test fun plainHttpIsOnlyAllowedForLocalHostsAfterConsent() {
        listOf("10.0.0.1", "10.255.255.254", "172.16.0.1", "172.31.255.254", "192.168.0.4").forEach {
            assertTrue(it, CyclingClawEndpointPolicy.privateIpv4(it))
            assertNull(CyclingClawEndpointPolicy.baseProblem("http://$it:8001", true))
            assertEquals(
                CyclingClawError.LOCAL_HTTP,
                CyclingClawEndpointPolicy.baseProblem("http://$it:8001", false)
            )
        }
        listOf("172.15.255.255", "172.32.0.1", "192.169.0.1", "8.8.8.8", "192.168.256.4",
            "192.168.0.4.evil.com", "::1").forEach {
            assertFalse(it, CyclingClawEndpointPolicy.privateIpv4(it))
        }
        assertEquals(
            CyclingClawError.LOCAL_HTTP,
            CyclingClawEndpointPolicy.baseProblem("http://example.com", true)
        )
    }

    @Test fun unsafeBaseUrlsAreRejected() {
        listOf("not a url", "ftp://example.com", "https://user:secret@example.com",
            "https://example.com/api?key=1", "https://example.com/api#fragment",
            "https://example.com/../admin", "https://example.com:0").forEach {
            assertEquals(it, CyclingClawError.URL, CyclingClawEndpointPolicy.baseProblem(it, true))
        }
    }

    @Test fun apiUrlSupportsBaseWithOrWithoutTrailingApi() {
        assertEquals(
            "https://cyclingclaw.icu/api/auth/native-login",
            CyclingClawEndpointPolicy.apiUrl("https://cyclingclaw.icu/", "/auth/native-login")
        )
        assertEquals(
            "https://cyclingclaw.icu/api/auth/native-login",
            CyclingClawEndpointPolicy.apiUrl("https://cyclingclaw.icu/api", "/auth/native-login")
        )
        assertEquals(
            "https://example.com/cc/api/me/training-events",
            CyclingClawEndpointPolicy.apiUrl("https://example.com/cc", "/me/training-events")
        )
    }

    @Test fun requestUrlsMayCarryTheApiQuery() {
        assertNull(
            CyclingClawEndpointPolicy.requestProblem(
                "https://cyclingclaw.icu/api/me/training-events?start=2026-01-01&end=2026-02-01",
                false
            )
        )
        assertEquals(
            CyclingClawError.URL,
            CyclingClawEndpointPolicy.requestProblem("https://cyclingclaw.icu/api/x#frag", false)
        )
    }
}
