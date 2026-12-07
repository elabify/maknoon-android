package com.elabify.app.maknoon.ui.iddocument

import com.elabify.musnad.wallet.ethereum.EthereumNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Parity with iOS EthereumNetworkCAIP2Tests.
 *
 * Android already resolved an anchor's RPC generically through
 * `fromChainId`, which is why Polygon anchors worked here while iOS, with a
 * two-entry literal map, skipped them. These assertions exist so the generic
 * path cannot quietly regress into a hardcoded one on this side either.
 */
class EthereumNetworkCaip2Test {

    private fun forCaip2(caip2: String): EthereumNetwork? {
        val parts = caip2.lowercase().split(":", limit = 2)
        if (parts.size != 2 || parts[0] != "eip155") return null
        val id = parts[1].toLongOrNull() ?: return null
        return EthereumNetwork.fromChainId(id)
    }

    @Test
    fun `chain ids are unique`() {
        val ids = EthereumNetwork.entries.map { it.chainId }
        assertEquals("two networks share a chain id", ids.size, ids.toSet().size)
    }

    @Test
    fun `polygon resolves from its caip2 id`() {
        assertEquals(EthereumNetwork.POLYGON, forCaip2("eip155:137"))
    }

    @Test
    fun `every known network is reachable from its own caip2 id`() {
        for (net in EthereumNetwork.entries) {
            assertEquals("$net not reachable by CAIP-2", net, forCaip2("eip155:${net.chainId}"))
        }
    }

    @Test
    fun `matching is case insensitive`() {
        assertEquals(EthereumNetwork.POLYGON, forCaip2("EIP155:137"))
    }

    @Test
    fun `non evm and unknown ids do not resolve`() {
        assertNull(forCaip2("solana:EtWTRABZaYq6iMfeYKouRu166VU2xqa1"))
        assertNull(forCaip2("eip155:999999"))
        assertNull(forCaip2("eip155:"))
        assertNull(forCaip2("137"))
        assertNull(forCaip2("eip155:0x89"))
    }
}
