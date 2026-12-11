// Mirrors iOS HolderDIDTests: the network token is inert for holders, so
// matching compares the key fingerprint and a pre-rename credential must not
// orphan. Also pins that this did not become permissive.

package com.elabify.musnad.identity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HolderDidMatchTest {
    private val fp = "a269a3ed05270fa63146c29a08f3306fa23d9ddf"
    private val legacy = "did:elabify:sepolia:holder:0x$fp"
    private val current = "did:elabify:key:holder:0x$fp"

    @Test fun newDerivationUsesChainIndependentToken() {
        assertEquals("did:elabify:key:holder:0x", HolderDid.PREFIX)
    }

    @Test fun legacyCredentialStillMatchesItsHolder() {
        assertTrue(HolderDid.same(legacy, current), "a pre-rename credential must not orphan")
        assertTrue(HolderDid.same(current, legacy))
    }

    @Test fun anyFutureTokenAlsoMatches() {
        assertTrue(HolderDid.same("did:elabify:base:holder:0x$fp", current))
    }

    @Test fun differentFingerprintNeverMatches() {
        val other = "did:elabify:key:holder:0x" + "b".repeat(40)
        assertFalse(HolderDid.same(current, other))
        assertFalse(HolderDid.same(legacy, other))
    }

    @Test fun issuerDidsKeepComparingStrictly() {
        assertFalse(HolderDid.same("did:elabify:sepolia:issuer:examplebank",
                                   "did:elabify:base:issuer:examplebank"))
        assertTrue(HolderDid.same("did:elabify:sepolia:issuer:examplebank",
                                  "did:elabify:sepolia:issuer:examplebank"))
    }

    @Test fun malformedFingerprintFallsBackToExactEquality() {
        assertNull(HolderDid.fingerprint("did:elabify:key:holder:0xabc"))
        assertFalse(HolderDid.same("did:elabify:key:holder:0xabc",
                                   "did:elabify:sepolia:holder:0xabc"))
    }

    @Test fun nullsNeverMatch() {
        assertFalse(HolderDid.same(null, current))
        assertFalse(HolderDid.same(null, null))
    }
}
