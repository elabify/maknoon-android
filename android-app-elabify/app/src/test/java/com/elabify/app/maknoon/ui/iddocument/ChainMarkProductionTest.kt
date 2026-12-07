package com.elabify.app.maknoon.ui.iddocument

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The set of chains a holder sees without opting into testnet anchors.
 *
 * One decision expressed twice, here and in iOS ChainMark.productionChains,
 * with nothing structural keeping them equal. A chain added on one platform and
 * not the other means the same credential shows a different set of anchors
 * depending on the phone.
 *
 * Note the neighbouring KNOWN_MAINNETS set is NOT this one: it drives the red
 * testnet pill and legitimately holds more chains. Visibility is gated by
 * PRODUCTION_CHAINS, via isProductionChain.
 *
 * Mirrors iOS ChainMarkProductionTests.
 */
class ChainMarkProductionTest {

    @Test
    fun `polygon is shown by default`() {
        // eip155:137 carries real credentials, so an anchor there must not need
        // the testnet opt-in to be visible.
        assertTrue(isProductionChain("eip155:137"))
    }

    @Test
    fun `ethereum and base are shown by default`() {
        assertTrue(isProductionChain("eip155:1"))
        assertTrue(isProductionChain("eip155:8453"))
    }

    @Test
    fun `testnets stay hidden`() {
        for (id in listOf("eip155:11155111", "eip155:84532", "eip155:688689")) {
            assertFalse("$id must not be shown by default", isProductionChain(id))
        }
    }

    @Test
    fun `matching is case insensitive`() {
        assertTrue(isProductionChain("EIP155:137"))
    }

    @Test
    fun `an unknown chain is not production`() {
        // Fail closed: an unrecognised chain must never be presented as production.
        assertFalse(isProductionChain("eip155:999999"))
    }
}
