package com.elabify.musnad.data

import com.elabify.musnad.present.ParsedCredential
import com.elabify.musnad.identity.HolderDid

/**
 * Which claims distinguish two credentials of the SAME schema from the same
 * issuer about the same subject.
 *
 * A reissued credential carries a NEW cid, and the table is keyed on cid, so a
 * plain upsert leaves the stale copy sitting beside the fresh one. The holder
 * then sees two of the same credential with no way to tell them apart. The fix
 * is to supersede on insert, which is what iOS does.
 *
 * But (issuer, subject, schema) is not enough to decide two credentials are the
 * same thing. Two `walletControlEth/v1` credentials for two different wallets
 * match on all three and differ only in a claim, so superseding on that alone
 * would destroy the first binding, which is the bug this guards against on the
 * iOS side.
 *
 * So a schema may declare the claims that identify WHICH instance it is.
 * A schema with no entry is "one per issuer+subject", the safe default for
 * identity documents.
 *
 * Mirrors iOS CredentialInstanceKey.swift. The two tables must agree, or a
 * backup restored across platforms gains or loses credentials.
 */
object CredentialInstanceKey {

    /** Claims identifying the instance, for schemas that can have several. */
    fun claimsForSchema(schema: String): List<String> = when (schema) {
        // A wallet attestation is about one address on one chain.
        "elabify://schema/global/walletControlEth/v1" -> listOf("chain", "walletAddress")
        // The Bitcoin attestation covers a SET of addresses, so the set itself
        // is the discriminator: re-attesting the same set supersedes, attesting
        // a different set is a new credential.
        "elabify://schema/global/walletControlBtc/v1" -> listOf("chain", "addressList")
        // Someone can be an officer of more than one corporation.
        "elabify://schema/global/corporateOfficer/v1" -> listOf("corporationDid")
        // A wallet holds more than one passport: your own, a child's, a
        // renewed one alongside the expired original. All of them match on
        // issuer, subject and schema, so without this a credential for one
        // passport silently destroyed the credential for another.
        "elabify://schema/global/passport/v1" ->
            listOf("passportNumber", "dateOfBirth", "expiryDate")
        else -> emptyList()
    }

    /**
     * True when the two describe the same instance and may supersede one
     * another. Callers have already matched issuer, subject and schema.
     *
     * A claim missing from BOTH counts as matching; missing from only one does
     * not. That keeps a malformed or partial credential from silently replacing
     * a good one. A credential whose JSON will not parse is never treated as
     * the same instance, for the same reason.
     */
    fun sameInstance(a: CredentialEntity, b: CredentialEntity, schema: String): Boolean {
        val keys = claimsForSchema(schema)
        if (keys.isEmpty()) return true
        val left = parseClaims(a) ?: return false
        val right = parseClaims(b) ?: return false
        return keys.all { key -> left[key] == right[key] }
    }

    private fun parseClaims(e: CredentialEntity): Map<String, String?>? =
        runCatching {
            ParsedCredential.parse(e.credentialJson).claims.mapValues { (_, v) -> v.toString() }
        }.getOrNull()
}

/**
 * Insert `cred`, removing any older credential describing the SAME instance.
 *
 * Older is `createdAt <= cred.createdAt`, so an out-of-order insert (a restore
 * handing back an older copy) cannot delete the newer one.
 */
suspend fun CredentialDao.upsertSuperseding(cred: CredentialEntity) {
    val superseded = all().filter {
        it.issuerDid == cred.issuerDid &&
            HolderDid.same(it.subjectDid, cred.subjectDid) &&
            it.schema == cred.schema &&
            it.cid != cred.cid &&
            it.createdAt <= cred.createdAt &&
            CredentialInstanceKey.sameInstance(it, cred, cred.schema)
    }
    // Carry a nickname forward so superseding does not silently lose the name
    // the holder gave this credential.
    val inheritedNickname = cred.nickname ?: superseded.firstNotNullOfOrNull { it.nickname }
    superseded.forEach { delete(it.cid) }
    upsert(if (inheritedNickname == cred.nickname) cred else cred.copy(nickname = inheritedNickname))
}
