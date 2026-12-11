package com.elabify.musnad.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Credentials are keyed on cid, so a reissued credential never replaced the
 * stale copy and the holder saw two of the same thing. Inserts now supersede.
 *
 * But (issuer, subject, schema) alone does not mean "the same credential". Two
 * wallet attestations for two different wallets match on all three and differ
 * only in a claim, so superseding on that alone would destroy the first
 * binding. These lock both halves.
 *
 * Mirrors iOS CredentialInstanceKeyTests. The two tables must agree, or a
 * backup restored across platforms gains or loses credentials.
 */
class CredentialInstanceKeyTest {

    private fun entity(
        cid: String,
        schema: String,
        claims: Map<String, String> = emptyMap(),
        iss: String = "did:elabify:sepolia:issuer:musnad",
        sub: String = "did:elabify:sepolia:holder:0xabc",
        createdAt: Long = 1_700_000_000L,
    ): CredentialEntity {
        val claimsJson = claims.entries.joinToString(",") { """"${it.key}":"${it.value}"""" }
        val json = """{"header":{"v":1,"iss":"$iss","sub":"$sub","iat":1700000000,""" +
            """"cid":"$cid","root":"0x11","schema":"$schema"},""" +
            """"headerSig":"0x00","claims":{$claimsJson},""" +
            """"merkleTree":{"sortedKeys":[],"leafHashes":[],"root":"0x11","depth":0}}"""
        return CredentialEntity(
            cid = cid,
            issuerDid = iss,
            subjectDid = sub,
            schema = schema,
            credentialJson = json,
            nickname = null,
            createdAt = createdAt,
        )
    }

    private val ethWallet = "elabify://schema/global/walletControlEth/v1"
    private val btcWallet = "elabify://schema/global/walletControlBtc/v1"
    private val officer = "elabify://schema/global/corporateOfficer/v1"
    private val passport = "elabify://schema/global/passport/v1"

    @Test
    fun `reissuing the same passport still supersedes`() {
        val id = mapOf(
            "passportNumber" to "X00000001",
            "dateOfBirth" to "1990-01-01",
            "expiryDate" to "2035-01-01",
        )
        val old = entity("a", passport, id + mapOf("givenName" to "Ada"))
        val new = entity("b", passport, id + mapOf("givenName" to "Ada Grace"))
        assertTrue(CredentialInstanceKey.sameInstance(old, new, passport))
    }

    @Test
    fun `a second passport does not supersede the first`() {
        // A holder can carry their own passport and a child's. Both match on
        // issuer, subject and schema, so without an instance key the newer one
        // silently destroyed the older one's credential.
        val mine = entity("a", passport, mapOf(
            "passportNumber" to "X00000001",
            "dateOfBirth" to "1990-01-01",
            "expiryDate" to "2035-01-01",
        ))
        val childs = entity("b", passport, mapOf(
            "passportNumber" to "X00000002",
            "dateOfBirth" to "2015-06-15",
            "expiryDate" to "2030-06-15",
        ))
        assertFalse(CredentialInstanceKey.sameInstance(mine, childs, passport))
    }

    @Test
    fun `two ethereum wallets are different instances`() {
        val first = entity("a", ethWallet, mapOf("chain" to "eip155:11155111", "walletAddress" to "0xAAA"))
        val second = entity("b", ethWallet, mapOf("chain" to "eip155:11155111", "walletAddress" to "0xBBB"))
        assertFalse(CredentialInstanceKey.sameInstance(first, second, ethWallet))
    }

    @Test
    fun `reattesting the same wallet still supersedes`() {
        val old = entity("a", ethWallet, mapOf("chain" to "eip155:11155111", "walletAddress" to "0xAAA"))
        val fresh = entity("b", ethWallet, mapOf("chain" to "eip155:11155111", "walletAddress" to "0xAAA"))
        assertTrue(CredentialInstanceKey.sameInstance(old, fresh, ethWallet))
    }

    @Test
    fun `same address on a different chain is a different instance`() {
        val sepolia = entity("a", ethWallet, mapOf("chain" to "eip155:11155111", "walletAddress" to "0xAAA"))
        val base = entity("b", ethWallet, mapOf("chain" to "eip155:8453", "walletAddress" to "0xAAA"))
        assertFalse(CredentialInstanceKey.sameInstance(sepolia, base, ethWallet))
    }

    @Test
    fun `bitcoin discriminates on the address set`() {
        val one = entity("a", btcWallet, mapOf("chain" to "bip122:testnet", "addressList" to "tb1q-one"))
        val two = entity("b", btcWallet, mapOf("chain" to "bip122:testnet", "addressList" to "tb1q-two"))
        assertFalse(CredentialInstanceKey.sameInstance(one, two, btcWallet))
    }

    @Test
    fun `officer of two corporations keeps both`() {
        val corpA = entity("a", officer, mapOf("corporationDid" to "did:corpA", "role" to "CEO"))
        val corpB = entity("b", officer, mapOf("corporationDid" to "did:corpB", "role" to "CFO"))
        assertFalse(CredentialInstanceKey.sameInstance(corpA, corpB, officer))
    }

    @Test
    fun `role change at the same corporation supersedes`() {
        val before = entity("a", officer, mapOf("corporationDid" to "did:corpA", "role" to "CFO"))
        val after = entity("b", officer, mapOf("corporationDid" to "did:corpA", "role" to "CEO"))
        assertTrue(CredentialInstanceKey.sameInstance(before, after, officer))
    }

    @Test
    fun `a claim missing from only one side is not the same instance`() {
        val good = entity("a", ethWallet, mapOf("chain" to "eip155:11155111", "walletAddress" to "0xAAA"))
        val partial = entity("b", ethWallet, mapOf("chain" to "eip155:11155111"))
        assertFalse(CredentialInstanceKey.sameInstance(good, partial, ethWallet))
    }

    @Test
    fun `unparseable credential json is never the same instance`() {
        // Fail closed: a malformed credential must not be able to delete a good one.
        val good = entity("a", ethWallet, mapOf("chain" to "eip155:11155111", "walletAddress" to "0xAAA"))
        val broken = good.copy(cid = "b", credentialJson = "{not json")
        assertFalse(CredentialInstanceKey.sameInstance(good, broken, ethWallet))
    }

    @Test
    fun `the schema table agrees with iOS`() {
        // iOS CredentialInstanceKey.swift must list exactly these. A schema added
        // on one platform and not the other silently changes what a restored
        // backup contains.
        assertTrue(CredentialInstanceKey.claimsForSchema(ethWallet) == listOf("chain", "walletAddress"))
        assertTrue(CredentialInstanceKey.claimsForSchema(btcWallet) == listOf("chain", "addressList"))
        assertTrue(CredentialInstanceKey.claimsForSchema(officer) == listOf("corporationDid"))
        assertTrue(CredentialInstanceKey.claimsForSchema("elabify://schema/adgm/emiratesId/v1").isEmpty())
    }
}
