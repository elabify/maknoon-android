// Holder DID shape, and the only correct way to ask "is this the same holder?".
//
// A holder DID encodes a key fingerprint and nothing else:
//     did:elabify:<network>:holder:0x<rpo256Tagged(0x03, masterPublicKey)[0..20]>
// The <network> token is inert for holders. Holders are never written on chain
// (IdentityRegistry only has registerIssuer), so the token named a chain the
// identifier had no relationship with, and it stayed "sepolia" even on Base.
//
// It is now `key`, meaning not chain-bound. Credentials already issued carry
// the old token inside their ML-DSA-signed header, where it cannot be rewritten,
// so every comparison matches on the FINGERPRINT and ignores the token. That
// grandfathers existing credentials and makes any future token change a no-op.
//
// Not a weakening: the fingerprint is the whole of the key binding, so comparing
// fingerprints is exactly as strong as comparing full DIDs, and more correct.
//
// Mirrors iOS HolderDID.swift.

package com.elabify.musnad.identity

import com.elabify.core.rpo256Tagged
import com.elabify.musnad.crypto.toHex

object HolderDid {
    /** RPO-256 domain tag for the holder-DID fingerprint. */
    private const val HOLDER_DID_TAG = 0x03
    private const val FINGERPRINT_LEN = 20

    /** Current, chain-independent prefix for newly derived holder DIDs. */
    const val PREFIX = "did:elabify:key:holder:0x"

    /** Separates the inert network token from the fingerprint. */
    private const val MARKER = ":holder:0x"

    fun fromMasterPublicKey(masterPublicKey: ByteArray): String {
        val fingerprint = rpo256Tagged(HOLDER_DID_TAG, masterPublicKey).copyOfRange(0, FINGERPRINT_LEN)
        return PREFIX + fingerprint.toHex()
    }

    /**
     * The 20-byte fingerprint a holder DID encodes, lowercased; null when the
     * string is not a holder DID (an issuer DID, for example).
     */
    fun fingerprint(did: String?): String? {
        if (did == null) return null
        val i = did.indexOf(MARKER)
        if (i < 0) return null
        val hex = did.substring(i + MARKER.length).lowercase()
        if (hex.length != 40 || !hex.all { it in "0123456789abcdef" }) return null
        return hex
    }

    /**
     * Same holder? Compares key fingerprints, never the network token. Falls
     * back to exact equality for non-holder DIDs so issuer DIDs, which DO carry
     * a meaningful chain, keep comparing strictly.
     */
    fun same(a: String?, b: String?): Boolean {
        val fa = fingerprint(a)
        val fb = fingerprint(b)
        if (fa != null && fb != null) return fa == fb
        return a != null && b != null && a == b
    }
}
