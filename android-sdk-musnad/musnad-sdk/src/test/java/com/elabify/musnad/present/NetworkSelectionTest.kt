package com.elabify.musnad.present

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 *  Locks which chain a credential is presented and verified on: the verifier's
 *  `filter.networks` clause crossed with the credential's anchors, the chains
 *  this build can read, and the holder's configured preference.
 *
 *  Drives `src/test/resources/network-selection-kat.json`, a byte-identical
 *  copy of elabify-core/test-vectors/network-selection.kat.json, which the
 *  TypeScript suite reads directly and the Swift suite embeds inline. The
 *  point of the shared corpus is that the three surfaces cannot silently
 *  disagree about which ledger a credential gets checked against.
 */
class NetworkSelectionTest {

    private fun kat(): JSONObject {
        val stream = javaClass.classLoader!!.getResourceAsStream("network-selection-kat.json")
        assertNotNull(stream, "network-selection-kat.json missing from test resources")
        return JSONObject(stream.bufferedReader().use { it.readText() })
    }

    private fun clause(o: JSONObject?): VerifierFilterClause? {
        if (o == null) return null
        val list = o.optJSONArray("list")?.let { arr ->
            (0 until arr.length()).map { arr.getString(it) }
        }
        return VerifierFilterClause(o.getString("mode"), list)
    }

    private fun strings(o: JSONObject, key: String): List<String> {
        val arr = o.getJSONArray(key)
        return (0 until arr.length()).map { arr.getString(it) }
    }

    @Test
    fun `selection matches the shared KAT`() {
        val vectors = kat().getJSONArray("vectors")
        // Guard the corpus itself: a missing or emptied resource would turn
        // every assertion below into zero assertions and still report a pass.
        assertTrue(vectors.length() >= 15, "KAT corpus looks truncated")

        for (i in 0 until vectors.length()) {
            val v = vectors.getJSONObject(i)
            val name = v.getString("name")
            val input = v.getJSONObject("input")
            val expected = v.getJSONObject("expected")

            val got = NetworkSelector.select(
                requested = clause(input.optJSONObject("requested")),
                anchors = strings(input, "anchors"),
                reachable = strings(input, "reachable"),
                preferred = if (input.isNull("preferred")) null else input.getString("preferred"),
            )

            val wantChain = if (expected.isNull("chain")) null else expected.getString("chain")
            assertEquals(wantChain, got.chain, "chain mismatch: $name")
            assertEquals(expected.getString("reason"), got.reason.wire, "reason mismatch: $name")
        }
    }

    /** The preference is a tiebreak, never an override. */
    @Test
    fun `preference never overrides the verifier`() {
        val got = NetworkSelector.select(
            requested = VerifierFilterClause("allow", listOf("eip155:11155111")),
            anchors = listOf("eip155:8453", "eip155:11155111"),
            reachable = listOf("eip155:8453", "eip155:11155111"),
            preferred = "eip155:8453",
        )
        assertEquals("eip155:11155111", got.chain)
    }

    @Test
    fun `preference never overrides reachability`() {
        val got = NetworkSelector.select(
            requested = null,
            anchors = listOf("eip155:8453", "eip155:11155111"),
            reachable = listOf("eip155:11155111"),
            preferred = "eip155:8453",
        )
        assertEquals("eip155:11155111", got.chain)
    }

    /** An unknown mode is still a constraint; guessing could present on a
     *  chain the verifier refuses. */
    @Test
    fun `unknown clause mode fails closed`() {
        val got = NetworkSelector.select(
            requested = VerifierFilterClause("denylist", listOf("eip155:1")),
            anchors = listOf("eip155:8453"),
            reachable = listOf("eip155:8453"),
            preferred = null,
        )
        assertNull(got.chain)
        assertEquals(NetworkSelectionReason.UNSUPPORTED_CLAUSE, got.reason)
    }

    /** The wire format must stay signature-compatible: a filter without a
     *  networks clause has to serialize exactly as it did before the field
     *  existed, or every previously-signed request stops verifying. */
    @Test
    fun `absent networks clause is omitted from the canonical json`() {
        val without = VerifierFilter(null, null, listOf("name"), null).toJson()
        assertTrue(!without.has("networks"), "null networks must not appear in the JSON")

        val with = VerifierFilter(
            null, null, listOf("name"), VerifierFilterClause("allow", listOf("eip155:8453")),
        ).toJson()
        assertEquals("allow", with.getJSONObject("networks").getString("mode"))
    }

    /** Round-trips, so a request built by one surface is read identically by
     *  another. */
    @Test
    fun `networks clause round-trips through json`() {
        val original = VerifierFilter(
            issuers = null,
            schemas = null,
            requiredClaims = listOf("name"),
            networks = VerifierFilterClause("allow", listOf("eip155:8453", "eip155:1")),
        )
        val back = VerifierFilter.fromJson(original.toJson())
        assertEquals(original.networks?.mode, back.networks?.mode)
        assertEquals(original.networks?.list, back.networks?.list)
        assertNull(VerifierFilter.fromJson(VerifierFilter(null, null, emptyList()).toJson()).networks)
    }
}
