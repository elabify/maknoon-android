// Re-mint credentials onto ledgers they cannot currently reach. The Android
// analog of iOS HolderStore.upgradeCredentialsToNewLedgers.
//
// Why a re-mint and not just another anchor: an anchor row is additive and not
// bound by allowedNetworks, so the issuer's /reanchor can already put an
// existing credential on a new chain. What it cannot do is make the credential
// DECLARE that chain, because allowedNetworks sits inside the ML-DSA-signed
// header. A credential issued when only testnets existed can therefore never
// declare a mainnet that came later. Only a fresh credential can, which is why
// this supersedes rather than patches.
//
// The issuer decides whether anything is needed: with no new ledger it skips
// with `no_new_ledger` and the wallet keeps what it has, so this is safe to
// offer even when nothing has changed.

package com.elabify.app.maknoon.ui.identity

import android.content.Context
import android.util.Log
import androidx.fragment.app.FragmentActivity
import com.elabify.app.maknoon.R
import com.elabify.app.maknoon.ui.BiometricGate
import com.elabify.app.maknoon.ui.settings.KnownIssuersStore
import com.elabify.musnad.data.MaknoonStore
import com.elabify.musnad.identity.IdentitySession
import com.elabify.musnad.identity.IdentityStore
import com.elabify.musnad.net.IssuerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.elabify.musnad.identity.HolderDid

object LedgerUpgrade {

    /**
     * What asking the issuer for new networks actually produced.
     *
     * Four cases, not two. Reporting a failure as "nothing to do" is the bug
     * this type exists to prevent: they are different answers, and only one of
     * them is worth retrying.
     */
    sealed interface Outcome {
        /** Re-minted; [newLedgers] are newly declared. */
        data class Upgraded(val newLedgers: List<String>) : Outcome

        /**
         * The issuer already holds a NEWER credential for this schema, so it is
         * being collected rather than a third one minted.
         */
        data object Collect : Outcome

        /** This credential already declares every available network. */
        data object AlreadyCurrent : Outcome

        /** Queued to anchor on these chains, with no new credential involved. */
        data class Anchoring(val chains: List<String>) : Outcome

        /** The issuer declined, with its reason. NOT the same as "nothing to
         *  do": a wallet attestation needing re-attestation is actionable, and
         *  reporting it as "already on every network" hid that. */
        data class Declined(val why: String) : Outcome

        /** Could not reach the issuer, or it refused. */
        data class Failed(val reason: String) : Outcome
    }

    /**
     * Re-mint ONE credential onto ledgers it cannot currently reach.
     *
     * Scoped to a single credential on purpose: a holder acting on one card
     * must not re-mint every other credential they own, each of which costs
     * gas on every chain it anchors to.
     */
    suspend fun runForCredential(
        context: Context,
        credentialId: String,
    ): Outcome = withContext(Dispatchers.IO) {
        val store = IdentityStore(context)
        val sandwich = runCatching { IdentitySession.loadCached(store) }.getOrNull()
            ?: return@withContext Outcome.Failed("identity unavailable")
        // Gate the master-key signature behind biometrics, as iOS does by
        // passing a localizedReason to signWithMaster. IdentitySandwich's own
        // docs require the UI to do this; without it, Android would supersede
        // and revoke a credential with no user confirmation while the same
        // action on iOS asks for Face ID.
        if (!authorizeNewNetworks(context)) {
            return@withContext Outcome.Failed(context.getString(R.string.anchors_new_networks_declined))
        }
        val knownIssuers = KnownIssuersStore(context)
        val holderDid = sandwich.holderDid
        val pubHex = "0x" + sandwich.masterPublicKey.joinToString("") { "%02x".format(it) }
        val pendingPickups = PendingPickupsStore(context)
        var lastError: String? = null

        // Settle ownership OFFLINE, before any network call. A credential whose

        // subject is not this wallet's holder DID can never be reissued here:

        // every issuer scopes its lookup by (subject_did, credential_id) so one

        // holder cannot re-mint another's credential, and each correctly answers

        // not_found. Asking anyway produced "no issuer recognises this

        // credential", which blamed the issuer list for a fact sitting in the

        // credential's own signed header. It also told every known issuer a

        // credential id that was none of their business.

        val subject = runCatching {

            MaknoonStore.open(context).credentials().all()

                .firstOrNull { it.cid == credentialId }?.subjectDid

        }.getOrNull()

        if (subject != null && !HolderDid.same(subject, holderDid)) {

            Log.i(TAG, "subject mismatch, not asking any issuer")

            return@withContext Outcome.Declined(

                context.getString(R.string.anchors_declined_not_your_credential, subject, holderDid)

            )

        }


        for (host in knownIssuers.hosts) {
            val base = knownIssuers.outboundBaseUrl(host) ?: continue
            try {
                val client = IssuerClient(base)
                val nonce = client.reissueChallenge(holderDid)
                val msg = "elabify-reissue:v1:$holderDid:$nonce".toByteArray(Charsets.UTF_8)
                val sigHex = "0x" + sandwich.signWithMaster(msg).joinToString("") { "%02x".format(it) }
                val raw = client.reissue(
                    holderDid = holderDid,
                    masterPublicKeyHex = pubHex,
                    nonce = nonce,
                    signatureHex = sigHex,
                    onlyIfNewLedger = true,
                    revokeSuperseded = true,
                    credentialIds = listOf(credentialId),
                )
                val root = JSONObject(raw)

                // The issuer holds a newer copy: collect it instead of minting
                // a third credential.
                root.optJSONArray("collect")?.optJSONObject(0)?.let { c ->
                    val cid = c.optString("credentialId")
                    val url = c.optString("pickupUrl")
                    if (cid.isNotEmpty() && url.isNotEmpty()) {
                        pendingPickups.add(
                            PendingPickup(
                                credentialId = cid,
                                pickupUrl = url,
                                humanLabel = "Verified credential",
                                schemaUri = c.optString("schema").ifEmpty { null },
                                startedAt = System.currentTimeMillis(),
                                issuerBaseUrl = base,
                            ),
                        )
                        Log.i(TAG, "collect ${cid.take(10)}")
                        return@withContext Outcome.Collect
                    }
                }

                // Anchoring onto a chain the credential already declares needs
                // no new credential at all, so it is its own outcome.
                root.optJSONArray("reanchored")?.optJSONObject(0)?.let { a ->
                    val arr = a.optJSONArray("chains")
                    val chains = buildList { for (i in 0 until (arr?.length() ?: 0)) add(arr!!.getString(i)) }
                    if (chains.isNotEmpty()) {
                        Log.i(TAG, "anchoring ${chains.joinToString(",")}")
                        return@withContext Outcome.Anchoring(chains)
                    }
                }

                root.optJSONArray("reissued")?.optJSONObject(0)?.let { o ->
                    val cid = o.optString("credentialId")
                    val url = o.optString("pickupUrl")
                    if (cid.isNotEmpty() && url.isNotEmpty()) {
                        pendingPickups.add(
                            PendingPickup(
                                credentialId = cid,
                                pickupUrl = url,
                                humanLabel = "Verified credential",
                                schemaUri = o.optString("schema").ifEmpty { null },
                                startedAt = System.currentTimeMillis(),
                                issuerBaseUrl = base,
                            ),
                        )
                        // Drop the superseded card only on a CONFIRMED revoke.
                        // If the revoke failed the old credential is still
                        // valid, and removing it would strand the holder until
                        // the replacement's pickup lands.
                        if (o.optBoolean("supersededRevoked", false)) {
                            o.optString("supersededCredentialId")
                                .takeIf { it.isNotEmpty() }
                                ?.let { old ->
                                    runCatching { MaknoonStore.open(context).credentials().delete(old) }
                                }
                        }
                        val gained = o.optJSONArray("newLedgers")?.let { l ->
                            (0 until l.length()).map { l.getString(it) }
                        } ?: emptyList()
                        Log.i(TAG, "upgraded +${gained.size}")
                        return@withContext Outcome.Upgraded(gained)
                    }
                }

                // Only ONE skip reason means "nothing to do". The rest are
                // things the holder can act on, and flattening them all into
                // "already on every available network" hid a wallet that needed
                // re-attesting and a schema the issuer had dropped.
                val skip = root.optJSONArray("skipped")?.optJSONObject(0)
                val reason = skip?.optString("reason")
                if (skip != null && reason != "not_found") {
                    return@withContext if (reason == "no_new_ledger") {
                        Outcome.AlreadyCurrent
                    } else {
                        Outcome.Declined(explain(context, reason ?: ""))
                    }
                }
                // "not_found" means this host does not hold the credential;
                // keep asking the others.
            } catch (e: Exception) {
                lastError = e.message ?: e.toString()
                Log.w(TAG, "$host: $lastError")
                continue
            }
        }
        // No host claimed it. If something threw, say so rather than claiming
        // there was nothing to do.
        lastError?.let { return@withContext Outcome.Failed(it) }
        // Every known issuer said not_found. Name the issuer the credential
        // itself claims: that is an offline fact we already hold, and it turns
        // a dead end into the one instruction that fixes it. Saying only "no
        // issuer recognises this" left no way to tell a missing host from a
        // credential this wallet's identity does not own.
        val issuerDid = runCatching {
            MaknoonStore.open(context).credentials().all()
                .firstOrNull { it.cid == credentialId }?.issuerDid
        }.getOrNull()
        Outcome.Declined(
            context.getString(
                R.string.anchors_declined_unknown_credential,
                issuerDid ?: context.getString(R.string.anchors_unidentifiable_issuer),
            )
        )
    }

    /** Turn an issuer skip reason into something the holder can act on. */
    private fun explain(context: Context, reason: String): String = when (reason) {
        "wallet_attestation_reattest_required" ->
            context.getString(R.string.anchors_declined_reattest_wallet)
        "schema_not_registered" ->
            context.getString(R.string.anchors_declined_schema_gone)
        "allowed_networks_unreadable" ->
            context.getString(R.string.anchors_declined_networks_unreadable)
        "newer_credential_uncollectable" ->
            context.getString(R.string.anchors_declined_newer_uncollectable)
        else -> context.getString(R.string.anchors_declined_other, reason)
    }

    /** Biometric confirmation for replacing a credential. Fails OPEN only
     *  when there is no FragmentActivity to host a prompt, matching the
     *  existing authorizeSend behaviour rather than inventing a new rule. */
    private suspend fun authorizeNewNetworks(context: Context): Boolean {
        val activity = context as? FragmentActivity ?: return true
        return BiometricGate.authenticate(
            activity,
            title = context.getString(R.string.anchors_new_networks_auth_title),
            subtitle = context.getString(R.string.anchors_new_networks_auth_subtitle),
        )
    }


    /** True while the wallet still holds this credential. Both success paths
     *  replace it with a new cid, so its disappearance is how the UI knows the
     *  pickup landed. */
    suspend fun holdsCredential(context: Context, credentialId: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                MaknoonStore.open(context).credentials().all().any { it.cid == credentialId }
            }.getOrDefault(true)
        }

    private const val TAG = "LedgerUpgrade"
}
