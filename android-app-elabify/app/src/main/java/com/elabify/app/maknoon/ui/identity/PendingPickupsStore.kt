// Background-polling store for credentials the issuer has minted but the
// holder has not yet picked up + imported, the Android analog of the iOS
// PendingPickupsStore.swift.
//
// Lifecycle:
//   - The passport-issuance flow appends a [PendingPickup] here (the ack's
//     pickupUrl + a human label) and returns the user to the Identity tab
//     immediately.
//   - The Identity tab drives a poll sweep on load and then every ~10s while
//     entries remain (see IdentityScreen's pending-pickup LaunchedEffect),
//     calling [pollOnce]. Each entry's pickup URL goes through the SDK facade
//     (MusnadIssuance.resolvePickup -> acceptIssuance), which polls, parses and
//     upserts into the encrypted credentials DAO, then the entry is removed.
//     Note the facade also enforces MaknoonConfig.allowedIssuerHosts, a check
//     this store did not have when it called IssuerClient directly.
//   - Entries can be cancelled by the user; that just removes the row locally.
//     The server-side credential is untouched and can be re-fetched later.
//   - Persisted to SharedPreferences so a pending pickup survives an app
//     restart; the Identity tab resumes polling on next load.
//
// iOS specifics vs Android:
//   - @Observable + UserDefaults  -> StateFlow + SharedPreferences.
//   - the store-owned polling Task -> a Compose LaunchedEffect in IdentityScreen
//     (lifecycle-bound to the tab), so this store stays a plain data + IO holder.
//   - JSONEncoder/Decoder([PendingPickup]) -> org.json array of objects.

package com.elabify.app.maknoon.ui.identity

import com.elabify.app.maknoon.R
import android.content.Context
import android.net.Uri
import com.elabify.app.maknoon.MaknoonSdkProvider
import com.elabify.app.maknoon.iddocument.AttestationStatus
import com.elabify.app.maknoon.iddocument.AttestationStatusClient
import com.elabify.maknoon.MaknoonError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * One credential the issuer has minted that we have not imported yet.
 *
 * @param credentialId issuer-side credential id; the stable identity of the
 *   pending row (deduped on this).
 * @param pickupUrl fully-qualified pickup URL the issuer handed back.
 * @param humanLabel label shown on the pending row (e.g. "Verified Identity").
 * @param schemaUri credential schema URI when known (forward-compat; not
 *   required for the import, which reads the schema from the parsed header).
 * @param startedAt epoch millis the pickup was queued; drives the row caption.
 * @param packetId the attestation packetId, set on a row RESERVED at submit
 *   time, before the issuer has decided anything. It is the only key the
 *   issuer will answer on, so it is recorded before the POST goes out.
 * @param issuerBaseUrl which issuer to ask about [packetId]. Stored per row
 *   because the issuer picker can change between submitting and resolving.
 */
data class PendingPickup(
    val credentialId: String,
    val pickupUrl: String,
    val humanLabel: String,
    val schemaUri: String?,
    val startedAt: Long,
    val packetId: String? = null,
    val issuerBaseUrl: String? = null,
) {
    /**
     * Stable identity of the row. A reserved row has no credentialId yet (the
     * issuer has not minted anything), so it is keyed by its packetId until
     * [PendingPickupsStore.promote] fills the real id in.
     */
    val rowId: String get() = credentialId.ifEmpty { packetId.orEmpty() }

    /**
     * True while this row is waiting on an operator rather than on a mint.
     * These two states look identical to a holder otherwise, and conflating
     * them is what made a stuck review indistinguishable from a lost one.
     */
    val isAwaitingIssuerDecision: Boolean get() = pickupUrl.isEmpty() && packetId != null
}

/**
 * The label to draw for [this] row, in the language active right now.
 *
 * [PendingPickup.humanLabel] is a PERSISTED value, so it cannot hold localized
 * text: a pickup queued in Arabic and viewed after switching to English would
 * still read Arabic. The stored value is therefore treated as a stable
 * sentinel, mapped to a resource here, and any label we do not recognize (a
 * future issuer-supplied one) is shown as stored.
 *
 * Doing it this way also repairs rows already on disk from before the string
 * existed, which a write-time fix would not.
 */
fun PendingPickup.displayLabel(context: Context): String = when (humanLabel) {
    PendingPickupsStore.PASSPORT_LABEL ->
        context.getString(R.string.pending_pickup_verified_identity)
    else -> humanLabel
}

/**
 * On-disk store of pending issuance pickups, with a single-sweep poller.
 *
 * Construct once per Identity tab (remember { ... }); the polling cadence is
 * owned by the caller (a LaunchedEffect), mirroring the iOS 10s loop.
 */
class PendingPickupsStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _pending = MutableStateFlow<List<PendingPickup>>(emptyList())

    /** Observable list of pending pickups. Collect this from Compose. */
    val pending: StateFlow<List<PendingPickup>> = _pending.asStateFlow()

    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * Last error per rowId, keyed the same way [pending] is. Deliberately not
     * persisted: an error is about the last sweep, and a stale one restored
     * from disk would be a lie about the current state.
     */
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    init {
        _pending.value = load()
    }

    /** Queue a pickup. Deduped on rowId; no-op if already present. */
    fun add(pickup: PendingPickup) {
        if (pickup.rowId.isEmpty()) return
        if (_pending.value.any { it.rowId == pickup.rowId }) return
        update(_pending.value + pickup)
    }

    /**
     * Fill in the issuer's answer on a row reserved at submit time, in place.
     *
     * In place, not add-then-remove: the row the holder is already looking at
     * becomes the anchoring row, instead of one disappearing and another
     * appearing in its place.
     */
    fun promote(rowId: String, credentialId: String, pickupUrl: String) {
        val next = _pending.value.map {
            if (it.rowId == rowId) {
                it.copy(
                    credentialId = credentialId.ifEmpty { it.credentialId },
                    pickupUrl = pickupUrl,
                )
            } else {
                it
            }
        }
        _errors.value = _errors.value - rowId
        update(next)
    }

    /** Remove a pickup the user cancelled (server-side credential untouched). */
    fun cancel(rowId: String) {
        _errors.value = _errors.value - rowId
        update(_pending.value.filterNot { it.rowId == rowId })
    }

    /**
     * Poll every pending entry once. A Ready credential is parsed + imported
     * into the credentials DAO (the same logic the Receive flow uses) and its
     * entry removed. Pending entries are left in place. Transient poll errors
     * are swallowed so the entry survives to the next sweep.
     *
     * @return true if at least one credential was imported (the caller can
     *   bump its reload key to surface the new card).
     */
    suspend fun pollOnce(): Boolean = withContext(Dispatchers.IO) {
        val issuance = MaknoonSdkProvider.sdk(appContext).issuance
        var importedAny = false
        // Snapshot so a cancel during the sweep does not surprise us.
        for (entry in _pending.value) {
            // A reserved row has no pickup URL to poll yet: the issuer has not
            // minted anything. Ask what became of the packet instead.
            if (entry.isAwaitingIssuerDecision) {
                pollIssuerDecision(entry)
                continue
            }
            // resolvePickup does pickup -> parse -> preview; acceptIssuance
            // does the upsert. Together they are the pickup/parse/upsert this
            // store used to open-code against IssuerClient + MaknoonStore.
            //
            // Three outcomes, and the middle one is why the facade grew
            // MaknoonError.IssuanceNotReady: "not minted yet" is the ordinary
            // answer for most of a pickup's life and must not look like a
            // fault. Both non-ready cases retry next sweep; they differ only
            // in what they mean, which matters for logging and backoff.
            val preview = try {
                issuance.resolvePickup(Uri.parse(entry.pickupUrl))
            } catch (_: MaknoonError.IssuanceNotReady) {
                continue                    // still minting
            } catch (_: MaknoonError) {
                continue                    // transient: retry next sweep
            }
            runCatching { issuance.acceptIssuance(preview) }.onSuccess {
                cancel(entry.rowId)
                importedAny = true
            }
        }
        importedAny
    }

    /**
     * Ask the issuer what became of one reserved submission.
     *
     * Every outcome is terminal for the ROW except pendingReview, and each
     * says something different to the holder. UnknownPacket in particular is
     * the case the old code could not express at all: the POST never landed,
     * so no amount of waiting will help and the holder has to send it again.
     */
    private suspend fun pollIssuerDecision(entry: PendingPickup) {
        val packetId = entry.packetId ?: return
        val base = entry.issuerBaseUrl ?: return
        try {
            when (val status = AttestationStatusClient().status(base, packetId)) {
                is AttestationStatus.PendingReview ->
                    _errors.value = _errors.value - entry.rowId
                is AttestationStatus.Approved -> {
                    val url = status.pickupUrl
                    if (url.isNullOrEmpty()) {
                        // Approved but not collectable (revoked, or the
                        // issuance row is gone). Say so rather than spinning
                        // forever on a pickup that will never arrive.
                        setError(
                            entry.rowId,
                            appContext.getString(R.string.pending_pickup_approved_no_link),
                        )
                    } else {
                        promote(entry.rowId, status.credentialId, url)
                    }
                }
                is AttestationStatus.Rejected -> setError(
                    entry.rowId,
                    status.reason?.let {
                        appContext.getString(R.string.pending_pickup_rejected_reason, it)
                    } ?: appContext.getString(R.string.pending_pickup_rejected),
                )
                AttestationStatus.UnknownPacket -> setError(
                    entry.rowId,
                    appContext.getString(R.string.pending_pickup_never_received),
                )
            }
        } catch (e: Exception) {
            // Soft-fail: the row survives to the next sweep. Transport errors
            // here are usually transient and recover on their own.
            setError(entry.rowId, e.message ?: e.toString())
        }
    }

    private fun setError(rowId: String, message: String) {
        _errors.value = _errors.value + (rowId to message)
    }

    // ---- persistence ----

    private fun update(next: List<PendingPickup>) {
        _pending.value = next
        persist(next)
    }

    private fun persist(items: List<PendingPickup>) {
        val arr = JSONArray()
        for (p in items) {
            arr.put(
                JSONObject()
                    .put("credentialId", p.credentialId)
                    .put("pickupUrl", p.pickupUrl)
                    .put("humanLabel", p.humanLabel)
                    .apply { p.schemaUri?.let { put("schemaUri", it) } }
                    .apply { p.packetId?.let { put("packetId", it) } }
                    .apply { p.issuerBaseUrl?.let { put("issuerBaseUrl", it) } }
                    .put("startedAt", p.startedAt),
            )
        }
        prefs.edit().putString(STORE_KEY, arr.toString()).apply()
    }

    private fun load(): List<PendingPickup> {
        val raw = prefs.getString(STORE_KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                // A row persisted by an older build always had both of
                // these; a reserved row has neither. Require only that the
                // row can still be identified, so old rows keep loading.
                val cid = o.optString("credentialId")
                val url = o.optString("pickupUrl")
                val packetId = o.optString("packetId").ifEmpty { null }
                if (cid.isEmpty() && packetId == null) return@mapNotNull null
                PendingPickup(
                    credentialId = cid,
                    pickupUrl = url,
                    humanLabel = o.optString("humanLabel", "Verified credential"),
                    schemaUri = if (o.has("schemaUri") && !o.isNull("schemaUri")) {
                        o.getString("schemaUri")
                    } else {
                        null
                    },
                    startedAt = o.optLong("startedAt", System.currentTimeMillis()),
                    packetId = packetId,
                    issuerBaseUrl = o.optString("issuerBaseUrl").ifEmpty { null },
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS = "pendingPickups.v1"
        private const val STORE_KEY = "pendingPickups.v1"

        /** Poll cadence, matching iOS PendingPickupsStore.pollIntervalSeconds. */
        const val POLL_INTERVAL_MS = 10_000L

        /** The passport credential label shown on the pending row. */
        const val PASSPORT_LABEL = "Verified Identity"
    }
}
