// Which chain the holder's verifier checks an issuer's IDENTITY on. The
// Android analog of the iOS global store.verificationPreferences, sharing its
// key name so a cross-platform backup carries the selection.
//
// Three different chains are involved in verifying one credential, and they
// are not interchangeable:
//
//   * the IDENTITY chain, carrying the IdentityRegistry that says whether this
//     issuer is registered, active and which key is current;
//   * the ANCHOR chain, carrying the batch root the credential was anchored
//     into, which the credential itself names per anchor;
//   * the WALLET chains, every network the holder happens to hold funds on.
//
// Only the first is a preference. The anchor chain is dictated by the
// credential and must never be substituted: asking Sepolia about a Polygon
// root returns a truthful `false` that MEANS "not anchored", which is a lie
// about Polygon.

package com.elabify.app.maknoon.ui.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import com.elabify.musnad.present.RegistryConfig

object VerificationPreferences {
    private lateinit var prefs: SharedPreferences

    private val chainState = mutableStateOf(DEFAULT_IDENTITY_CHAIN)

    /**
     * CAIP-2 chain whose IdentityRegistry answers "is this issuer real".
     *
     * Constrained to [RegistryConfig.pinnedChains]: a chain this build has no
     * registry addresses for cannot answer the question at all, and storing one
     * would turn every verification into an unexplained "unknown".
     */
    var identityChain: String
        get() = chainState.value
        set(v) {
            if (v !in RegistryConfig.pinnedChains) return
            chainState.value = v
            if (::prefs.isInitialized) prefs.edit().putString(CHAIN_KEY, v).apply()
        }

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("UserDefaults", Context.MODE_PRIVATE)
        reloadFromPrefs()
    }

    /** Re-read after a backup restore writes these keys underneath us. */
    fun reload() {
        if (::prefs.isInitialized) reloadFromPrefs()
    }

    private fun reloadFromPrefs() {
        // A stored value this build no longer pins (a registry retired, a chain
        // dropped) falls back rather than keeping a dead selection live.
        val stored = prefs.getString(CHAIN_KEY, null)
        chainState.value =
            if (stored != null && stored in RegistryConfig.pinnedChains) stored
            else DEFAULT_IDENTITY_CHAIN
    }

    /** Base mainnet, where the issuer is registered. */
    const val DEFAULT_IDENTITY_CHAIN: String = RegistryConfig.DEFAULT_IDENTITY_CHAIN

    private const val CHAIN_KEY = "app.verificationIdentityChain"
}
