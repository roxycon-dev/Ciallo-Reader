package com.example.library

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZLibraryLoginHostTest {
    @Test fun acceptsSelectedDomainAndKnownOfficialNodesWithSubdomains() {
        val known = listOf("z-lib.sk", "z-library.by", "1lib.sk")
        assertTrue(isTrustedZLibraryLoginHost("z-lib.sk", "z-lib.sk", known))
        assertTrue(isTrustedZLibraryLoginHost("zh.z-lib.sk", "z-lib.sk", known))
        assertTrue(isTrustedZLibraryLoginHost("Z-LIB.SK.", "z-lib.sk", known))
        assertTrue(isTrustedZLibraryLoginHost("z-library.by", "z-lib.sk", known))
        assertTrue(isTrustedZLibraryLoginHost("custom.example.org", "custom.example.org", emptyList()))
    }

    @Test fun rejectsThirdPartyLookalikeAndMissingHosts() {
        val known = listOf("z-lib.sk", "z-library.sk", "1lib.sk")
        assertFalse(isTrustedZLibraryLoginHost("evil.example", "z-lib.sk", known))
        assertFalse(isTrustedZLibraryLoginHost("z-lib.sk.evil.example", "z-lib.sk", known))
        assertFalse(isTrustedZLibraryLoginHost("evil-z-lib.sk", "z-lib.sk", known))
        assertFalse(isTrustedZLibraryLoginHost("z-lib.li", "z-lib.sk", known))
        assertFalse(isTrustedZLibraryLoginHost(null, "z-lib.sk", known))
        assertFalse(isTrustedZLibraryLoginHost("", "z-lib.sk", known))
        assertFalse(isTrustedZLibraryLoginHost("z-lib.sk", "  ", emptyList()))
    }
}
