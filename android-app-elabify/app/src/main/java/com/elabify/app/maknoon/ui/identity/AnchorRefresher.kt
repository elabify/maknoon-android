// Holder re-poll for later-landing anchors (ADR-0030). The Android analog of
// iOS HolderStore.refreshAnchors.
//
// Why this exists: the issuer marks a credential deliverable on the FIRST
// network whose batch lands, and the anchor set keeps growing afterwards. A
// wallet that only ever keeps the block captured at pickup therefore freezes
// on that first snapshot (often a single chain) and never shows the rest.
// Android had no re-poll at all, so its cards could only ever show what pickup
// happened to catch.
//
// The anchors endpoint is public and keyed by credential id, not by the
// one-time pickup token: an anchor is verifiable public chain data. We do not
// know WHICH known issuer minted a given cid, so we probe them by cid and stop
// at the first that answers.

package com.elabify.app.maknoon.ui.identity

import android.content.Context
import android.util.Log
import com.elabify.app.maknoon.iddocument.KnownIssuersProvider
import com.elabify.musnad.data.MaknoonStore
import com.elabify.musnad.net.MaknoonHttp
import com.elabify.musnad.present.AnchorDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

class AnchorRefresher(
    private val context: Context,
    private val knownIssuers: KnownIssuersProvider,
    private val http: MaknoonHttp = MaknoonHttp(),
) {

    /**
     * Merge any fuller anchor block into each stored credential.
     *
     * Returns the number of credentials actually updated, so a caller can
     * decide whether to trigger a reload instead of refreshing blindly.
     *
     * Best-effort and non-fatal throughout: a credential whose issuer is
     * offline, unknown to this wallet, or no longer holds the cid simply keeps
     * the block it already has.
     */
    suspend fun refresh(): Int = withContext(Dispatchers.IO) {
        val hosts = knownIssuers.hosts
        if (hosts.isEmpty()) return@withContext 0

        val dao = runCatching { MaknoonStore.open(context).credentials() }.getOrNull()
            ?: return@withContext 0
        val stored = runCatching { dao.all() }.getOrDefault(emptyList())
        if (stored.isEmpty()) return@withContext 0

        var updated = 0
        for (entity in stored) {
            val root = runCatching { JSONObject(entity.credentialJson) }.getOrNull() ?: continue

            // Compare the SET of chains, not the count. A count cannot tell
            // "same five" from "five different ones", and it cannot repair a
            // card showing none while the issuer holds a full set.
            val have = root.optJSONObject("anchor")
                ?.let { runCatching { AnchorDescriptor.fromJson(it) }.getOrNull() }
                ?.anchors?.map { it.chain }?.toSet()
                ?: emptySet()

            for (host in hosts) {
                val base = knownIssuers.outboundBaseUrl(host) ?: continue
                val fetched = fetchAnchors(base, entity.cid) ?: continue // wrong host / 404 / offline
                val got = fetched.anchors.map { it.chain }.toSet()

                // Anchors are additive on the issuer side, so `got` being a
                // superset is the normal growth case. The empty-`have` arm is
                // what repairs a card that lost its block entirely. Never
                // replace a richer local block with a poorer remote one.
                if (got.isNotEmpty() && got != have && (got.containsAll(have) || have.isEmpty())) {
                    root.put("anchor", fetched.toJson())
                    val merged = entity.copy(credentialJson = root.toString())
                    if (runCatching { dao.upsert(merged) }.isSuccess) {
                        updated++
                        Log.i(TAG, "anchors ${entity.cid}: ${have.size} -> ${got.size}")
                    }
                }
                // This host answered for the cid, so it is the issuer. Stop
                // probing whether or not anything changed.
                break
            }
        }
        updated
    }

    /**
     * GET {base}/v1/credentials/{cid}/anchors.
     *
     * The cid goes out exactly as the credential carries it, `0x` prefix
     * included: the issuer looks it up by exact id and answers 404 for a
     * stripped one. Returns null on any failure, which the caller reads as
     * "not this host".
     */
    private fun fetchAnchors(base: String, cid: String): AnchorDescriptor? = try {
        val raw = http.getJson("${base.trimEnd('/')}/v1/credentials/$cid/anchors")
        JSONObject(raw).optJSONObject("anchor")?.let { AnchorDescriptor.fromJson(it) }
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val TAG = "AnchorRefresher"
    }
}
