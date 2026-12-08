// Ask the issuer what became of a passport submission, keyed by the packetId
// the holder generated before it ever sent the packet. The Android analog of
// iOS AttestationStatusClient.swift.
//
// Exists because the submission used to be unrecoverable. The only record that
// one had happened was the response to the POST, held in a screen's state;
// leave the screen and the holder had no way to find out that the issuer had
// the packet, no notification when an operator approved it, and no retry.
// Credentials were minted on the server that the phone never collected.

package com.elabify.app.maknoon.iddocument

import com.elabify.musnad.net.MaknoonHttp
import com.elabify.musnad.net.NetworkException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What the issuer says about one submitted packet. */
sealed interface AttestationStatus {
    /** Still waiting on an operator decision. */
    data class PendingReview(val reason: String?) : AttestationStatus

    /**
     * Approved. [pickupUrl] is a freshly-minted collection URL, present
     * whenever the credential is still collectable.
     */
    data class Approved(val credentialId: String, val pickupUrl: String?) : AttestationStatus

    /** An operator rejected it. */
    data class Rejected(val reason: String?) : AttestationStatus

    /**
     * The issuer has never seen this packetId: the POST did not land. The
     * caller should offer a resubmit rather than keep waiting.
     */
    data object UnknownPacket : AttestationStatus
}

class AttestationStatusClient(
    private val http: MaknoonHttp = MaknoonHttp(),
) {
    /** GET /v1/passport-attestation/by-packet/{packetId}. */
    suspend fun status(
        issuerBaseUrl: String,
        packetId: String,
    ): AttestationStatus = withContext(Dispatchers.IO) {
        val base = issuerBaseUrl.trim('/')
        val raw = try {
            http.getJson("$base/v1/passport-attestation/by-packet/$packetId")
        } catch (e: NetworkException) {
            // A 404 is a real answer, not a failure: the issuer never got the
            // packet. Treat it as such so the caller can act on it.
            if (e.status == 404) return@withContext AttestationStatus.UnknownPacket
            throw e
        }
        val o = JSONObject(raw)
        when (o.optString("status")) {
            "approved" -> AttestationStatus.Approved(
                credentialId = o.optString("credentialId"),
                pickupUrl = o.optString("pickupUrl").ifEmpty { null },
            )
            "rejected" -> AttestationStatus.Rejected(
                o.optString("rejectReason").ifEmpty { null },
            )
            else -> AttestationStatus.PendingReview(
                o.optString("proofPreVerifiedReason").ifEmpty { null },
            )
        }
    }
}
