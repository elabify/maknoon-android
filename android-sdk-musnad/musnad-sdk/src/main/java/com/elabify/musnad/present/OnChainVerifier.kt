// Holder-independent on-chain verification (ADR-0054, item 7). Android port of
// the iOS OnChainVerifier: the holder confirms the three chain-gated checks the
// offline verifier can only mark UNVERIFIED, by talking DIRECTLY to a public EVM
// RPC + the registry contracts. No issuer or verifier server is in the loop.
//
//   * issuerRegistered  -> IdentityRegistry.isActive(string did)
//   * notRevoked        -> RevocationRegistry.isRevoked(string did, bytes32 cid)
//   * rootCurrent       -> RevocationRegistry.isRootRecent(string,bytes32,uint256)
//   * headerSigValid    -> IdentityRegistry.getIssuerPubkey(string) + ML-DSA verify
//   * cscaProvenance    -> CscaRegistry.isValidAt(bytes32 certHash, uint64 ts)
//
// Trust notes (ADR-0054): a malicious RPC could lie (mitigation: user-configurable
// RPC); isRevoked(did, cid) discloses the credential id to the RPC provider (a
// privacy tradeoff; a self-hosted RPC avoids it).

package com.elabify.musnad.present

import com.elabify.musnad.crypto.MasterKey
import com.elabify.musnad.wallet.ethereum.MultiChainNative
import com.elabify.musnad.wallet.ethereum.EthereumRPCClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import wallet.core.jni.Hash

/** Registry addresses + RPC endpoint. Bundled Sepolia defaults; override via the
 *  issuer well-known doc / verifier info / Settings (bundle + discover). */
data class RegistryConfig(
    val rpcURL: String,
    val identityRegistry: String,
    val revocationRegistry: String,
    val cscaRegistry: String? = null,
) {
    companion object {
        /** Committed Sepolia deployment (smart-contracts/deployments/11155111.json).
         *  The RPC is NOT hardcoded: the registries live on Sepolia, so the caller
         *  passes the app's effective Sepolia RPC (EthereumSettings.rpcURL, which
         *  honors the user's per-network override and otherwise falls back to
         *  EthereumNetwork.SEPOLIA.defaultRPCURL). Keeps the on-chain verifier on
         *  the same endpoint the wallet already uses. */
        /** ADR-0072 (2026-07-30): the hardened redeploy replaced both registries.
         *  The retired originals (identity 0x8ca4260A…, revocation 0x56CCaCEf…)
         *  are still deployed and still answer, so a stale build keeps working,
         *  but they are frozen: they no longer receive issuer rotations,
         *  deactivations or new revocations. Reading them would report a stale
         *  issuer as active. Keep these in step with
         *  smart-contracts/deployments/11155111.json; the verifier-server test
         *  client-registry-parity.test.ts reads THIS file and asserts they
         *  match. */
        fun sepolia(rpcURL: String) = RegistryConfig(
            rpcURL = rpcURL,
            identityRegistry = "0xA228871E831F5AB6d220ce953c6A60D4F9a90d88",
            revocationRegistry = "0x2dC725379FCEb2611a646ED0b163c1E8E28E3579",
        )

        /** Polygon PoS (smart-contracts/deployments/137.json).
         *
         *  cscaRegistry is pinned: the registry holds the full 714-certificate
         *  pool, the same set Base carries. Verified on-chain 2026-12-07 by
         *  reading count() (714) and isAnchored() for sample certificates,
         *  against an RPC whose eth_chainId was confirmed to be 137. */
        fun polygon(rpcURL: String) = RegistryConfig(
            rpcURL = rpcURL,
            identityRegistry = "0x56CCaCEf210fc24007a8C327C10540Ea0d5ac52A",
            revocationRegistry = "0xcb51a95afeaC0Cd9698a4E46dA199476eC5E45B2",
            cscaRegistry = "0x0c3f236C2e1B621201817c4096Fd6DB68b8539D0",
        )

        /** Base (smart-contracts/deployments/8453.json). The default.
         *
         *  identityRegistry here is the PROXY 0xE7fEB505. Base's nonce sequence
         *  is offset by one from Ethereum and Polygon, so 0x56CCaCEf, the live
         *  proxy on those chains, is Base's uninitialized IMPLEMENTATION;
         *  reading it on Base returns a clean false for a registered issuer.
         *
         *  cscaRegistry is pinned: Base holds 714 anchored CSCA certificates.
         *  Ethereum and Polygon now hold the identical 714-certificate pool and
         *  are pinned too. Sepolia is deliberately NOT pinned: it sits at 687,
         *  so 27 certificates that verify on the mainnets would draw a hard
         *  negative there rather than a vacuous "not checked". Pin it once it
         *  is topped up. */
        fun base(rpcURL: String) = RegistryConfig(
            rpcURL = rpcURL,
            identityRegistry = "0xE7fEB5050E71Eb5Aa6040AE34380B1fF40abA2Ff",
            revocationRegistry = "0xd976ce0F0874df9b798814349DbB2D2F67eac54c",
            cscaRegistry = "0xc1F41F1F06E568b12C224e6220b6abd1799004B1",
        )

        /** Ethereum mainnet (smart-contracts/deployments/1.json).
         *
         *  Byte-identical addresses to Polygon's, because both chains were
         *  deployed by the same EOA from the same nonce sequence. Distinct
         *  contracts; only the chain id tells them apart, so the repeated
         *  cscaRegistry literal is correct rather than a copy-paste slip.
         *  Verified on-chain 2026-12-07: count() is 714 against an RPC whose
         *  eth_chainId was confirmed to be 1. */
        fun ethereum(rpcURL: String) = RegistryConfig(
            rpcURL = rpcURL,
            identityRegistry = "0x56CCaCEf210fc24007a8C327C10540Ea0d5ac52A",
            revocationRegistry = "0xcb51a95afeaC0Cd9698a4E46dA199476eC5E45B2",
            cscaRegistry = "0x0c3f236C2e1B621201817c4096Fd6DB68b8539D0",
        )

        /** Registries for one chain, or null when this build pins none for it.
         *
         *  Null rather than a Sepolia fallback, deliberately. The verifier
         *  server made exactly that substitution and so asked one chain about
         *  another chain's root, recording the inevitable false as "not
         *  anchored". A caller here gets nothing back and must say it could not
         *  check, which is a different answer from "the check failed".
         *
         *  Address collisions make the chain id load-bearing rather than
         *  cosmetic. Polygon's LIVE IdentityRegistry above is byte-identical to
         *  Sepolia's RETIRED RevocationRegistry, because every chain is
         *  deployed by the same EOA from the same nonce sequence. Resolving one
         *  of these addresses without its chain id is always a bug. */
        fun forCaip2(caip2: String, rpcURL: String): RegistryConfig? =
            when (caip2.lowercase()) {
                "eip155:8453" -> base(rpcURL)
                "eip155:1" -> ethereum(rpcURL)
                "eip155:137" -> polygon(rpcURL)
                "eip155:11155111" -> sepolia(rpcURL)
                else -> null
            }

        /** Chains this build pins registries for, in presentation order.
         *  Mirrors RegistryConfig.pinnedChains on iOS; a chain here must be
         *  resolvable by [forCaip2] or the picker offers something that cannot
         *  be checked. */
        val pinnedChains: List<String> = listOf(
            "eip155:8453",
            "eip155:1",
            "eip155:137",
            "eip155:11155111",
        )

        /** Human label for a pinned chain, for pickers and failure messages. */
        fun chainLabel(caip2: String): String = when (caip2.lowercase()) {
            "eip155:8453" -> "Base"
            "eip155:1" -> "Ethereum"
            "eip155:137" -> "Polygon"
            "eip155:11155111" -> "Ethereum Sepolia"
            else -> caip2
        }

        /** The network asked whether an issuer is registered when the holder
         *  has expressed no preference. Matches the iOS default. */
        const val DEFAULT_IDENTITY_CHAIN: String = "eip155:8453"
    }
}

sealed class OnChainTier {
    object Pass : OnChainTier()
    data class Fail(val reason: String) : OnChainTier()
    data class Unknown(val reason: String) : OnChainTier()
}

data class OnChainVerdict(
    val reachedChain: Boolean,
    val issuerRegistered: OnChainTier,
    val notRevoked: OnChainTier,
    val rootCurrent: OnChainTier,
    val headerSigValid: OnChainTier,
    val cscaProvenance: OnChainTier?,
) {
    /** True when the three chain gates + on-chain header signature all pass. */
    val fullyVerified: Boolean
        get() = issuerRegistered is OnChainTier.Pass && notRevoked is OnChainTier.Pass &&
            rootCurrent is OnChainTier.Pass && headerSigValid is OnChainTier.Pass
}

object OnChainVerifier {
    /** Generous root-freshness window for a holder-side sanity check. */
    private const val ROOT_WINDOW_SEC = 90L * 24 * 3600

    /** Reference-pass result: the verdict (headerSigValid left "unknown", since a
     *  badge carries no header to verify) + the on-chain issuer pubkey (so the
     *  caller can bind HAVID via the on-chain key rather than a credential sig). */
    data class ReferenceResult(val verdict: OnChainVerdict, val issuerPubkey: ByteArray?)

    suspend fun verify(
        config: RegistryConfig,
        header: CredentialHeader,
        headerSig: String,
        cscaCertIdHex: String?,
        anchorBatchRoot: String?,
        anchorRPCURL: String? = null,
        anchorRevocationRegistry: String? = null,
        anchorBatchTxHash: String? = null,
    ): OnChainVerdict = withContext(Dispatchers.IO) {
        // Reuse the reference pass, then layer headerSigValid on with the full header.
        val ref = verifyReference(
            config, header.iss, header.cid, header.iat, cscaCertIdHex,
            anchorBatchRoot, anchorRPCURL, anchorRevocationRegistry, anchorBatchTxHash,
        )
        val pk = ref.issuerPubkey
        val headerSigValid: OnChainTier = when {
            pk != null && pk.isNotEmpty() ->
                if (MasterKey.verify(pk, hexToBytes(headerSig), header.canonicalBytes())) OnChainTier.Pass
                else OnChainTier.Fail("Header signature does not verify against the on-chain issuer key")
            ref.verdict.reachedChain -> OnChainTier.Unknown("Issuer key not published on-chain")
            else -> ref.verdict.headerSigValid
        }
        ref.verdict.copy(headerSigValid = headerSigValid)
    }

    /**
     * On-chain checks needing only a credential REFERENCE (did + cid + iat +
     * anchor): issuerRegistered, notRevoked, rootCurrent, cscaProvenance, plus the
     * issuer's on-chain pubkey. Identity checks run on `config` (Sepolia);
     * revocation + root run on the anchor's chain (anchorRPCURL + the anchor's
     * RevocationRegistry). Used directly by the badge flow.
     */
    suspend fun verifyReference(
        config: RegistryConfig,
        did: String,
        cid: String,
        iat: Long,
        cscaCertIdHex: String?,
        anchorBatchRoot: String?,
        anchorRPCURL: String? = null,
        anchorRevocationRegistry: String? = null,
        anchorBatchTxHash: String? = null,
    ): ReferenceResult = withContext(Dispatchers.IO) {
        MultiChainNative.ensure() // keccak256 (selector) needs the native lib
        val rpc = EthereumRPCClient.orNull(config.rpcURL)
            ?: return@withContext ReferenceResult(unreachable("No RPC configured"), null)
        val anchorRpc = anchorRPCURL?.let { EthereumRPCClient.orNull(it) }
        val revRegistry = anchorRevocationRegistry ?: config.revocationRegistry
        var reached = false

        var issuerRegistered: OnChainTier = OnChainTier.Unknown("RPC unreachable")
        runCatching {
            val data = selector("isActive(string)") + word(0x20L) + stringTail(did)
            decodeBool(rpc.ethCall(config.identityRegistry, data))
        }.getOrNull()?.let {
            reached = true
            issuerRegistered = if (it) OnChainTier.Pass
            else OnChainTier.Fail("Issuer is not registered / not active on-chain")
        }

        var notRevoked: OnChainTier = OnChainTier.Unknown("No reachable anchor chain")
        var rootCurrent: OnChainTier =
            OnChainTier.Unknown("Carries no on-chain anchor for a supported network")
        if (anchorRpc != null) {
            runCatching {
                val data = selector("isRevoked(string,bytes32)") + word(0x40L) +
                    bytes32(cid) + stringTail(did)
                decodeBool(anchorRpc.ethCall(revRegistry, data))
            }.getOrNull()?.let {
                reached = true
                notRevoked = if (it) OnChainTier.Fail("Credential has been revoked on-chain") else OnChainTier.Pass
            } ?: run { notRevoked = OnChainTier.Unknown("Could not read the revocation registry") }

            if (!anchorBatchRoot.isNullOrEmpty() && !anchorBatchTxHash.isNullOrEmpty()) {
                // ADR-0022 amendment: a v2 batch root is valid if it was genuinely
                // anchored by the issuer (not merely "recent"). Confirm the anchor
                // tx emitted RevocationRegistry RootUpdated(did, root) from the
                // expected registry. Matches the server's wasRootAnchored.
                runCatching { anchorRpc.getTransactionReceipt(anchorBatchTxHash) }
                    .getOrNull()?.let { receipt ->
                        reached = true
                        rootCurrent = if (rootWasAnchored(receipt, revRegistry, did, anchorBatchRoot)) OnChainTier.Pass
                        else OnChainTier.Fail("Credential anchor root was not published in the anchor transaction on-chain")
                    } ?: run { rootCurrent = OnChainTier.Unknown("Could not read the anchor transaction on-chain") }
            }
        }

        var issuerPubkey: ByteArray? = null
        runCatching {
            val data = selector("getIssuerPubkey(string)") + word(0x20L) + stringTail(did)
            decodeFirstBytes(rpc.ethCall(config.identityRegistry, data))
        }.getOrNull()?.let { pubkey ->
            reached = true
            issuerPubkey = pubkey
        }

        var cscaProvenance: OnChainTier? = null
        val cscaRegistry = config.cscaRegistry
        if (cscaCertIdHex != null && cscaRegistry != null) {
            runCatching {
                val ts = maxOf(0L, iat)
                val data = selector("isValidAt(bytes32,uint64)") + bytes32(cscaCertIdHex) + word(ts)
                decodeBool(rpc.ethCall(cscaRegistry, data))
            }.getOrNull()?.let {
                reached = true
                cscaProvenance = if (it) OnChainTier.Pass
                else OnChainTier.Fail("Passport CSCA certificate was not anchored/valid at issuance")
            } ?: run { cscaProvenance = OnChainTier.Unknown("Could not read CSCA registry") }
        }

        ReferenceResult(
            OnChainVerdict(
                reached, issuerRegistered, notRevoked, rootCurrent,
                OnChainTier.Unknown("Needs the full credential (a badge is a reference)"),
                cscaProvenance,
            ),
            issuerPubkey,
        )
    }

    /** A verdict that says "I could not look", distinct from "the check
     *  failed". Public because callers that cannot even resolve a registry for
     *  the configured identity chain have to report the same shape rather than
     *  invent a pass or a fail. Mirrors iOS OnChainVerdict.unreachable. */
    fun unreachable(why: String) = OnChainVerdict(
        reachedChain = false,
        issuerRegistered = OnChainTier.Unknown(why),
        notRevoked = OnChainTier.Unknown(why),
        rootCurrent = OnChainTier.Unknown(why),
        headerSigValid = OnChainTier.Unknown(why),
        cscaProvenance = null,
    )

    // ---- minimal ABI encode/decode (selectors from the exact Solidity sig) ----

    private fun selector(signature: String): ByteArray =
        Hash.keccak256(signature.toByteArray(Charsets.US_ASCII)).copyOfRange(0, 4)

    /** Full keccak256 of a UTF-8 string as 0x-hex (event-signature topic0 + an
     *  indexed dynamic-string topic, which is keccak of the value bytes). */
    private fun keccakHex(s: String): String =
        "0x" + Hash.keccak256(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** Normalize a hex value to a 32-byte (0x + 64 lowercase) topic form. */
    private fun topic32(hex: String): String {
        var h = hex.removePrefix("0x").removePrefix("0X").lowercase()
        if (h.length > 64) h = h.takeLast(64)
        if (h.length < 64) h = "0".repeat(64 - h.length) + h
        return "0x$h"
    }

    /** True iff `receipt` has a RevocationRegistry RootUpdated log from `registry`
     *  binding this issuer `did` + `batchRoot`. Topics only: topic0 = keccak256 of
     *  the event signature, topic1 = keccak256(utf8(did)) (indexed string),
     *  topic2 = the indexed bytes32 root. */
    private fun rootWasAnchored(receipt: JSONObject, registry: String, did: String, batchRoot: String): Boolean {
        val topic0 = keccakHex("RootUpdated(string,string,bytes32,uint256,uint256)").lowercase()
        val topic1 = keccakHex(did).lowercase()
        val wantRoot = topic32(batchRoot)
        val reg = registry.lowercase()
        val logs = receipt.optJSONArray("logs") ?: return false
        for (i in 0 until logs.length()) {
            val log = logs.optJSONObject(i) ?: continue
            if (log.optString("address").lowercase() != reg) continue
            val topics = log.optJSONArray("topics") ?: continue
            if (topics.length() < 3) continue
            if (topics.getString(0).lowercase() == topic0 &&
                topics.getString(1).lowercase() == topic1 &&
                topic32(topics.getString(2)) == wantRoot
            ) {
                return true
            }
        }
        return false
    }

    /** 32-byte big-endian word for a uint / offset. */
    private fun word(value: Long): ByteArray {
        val out = ByteArray(32)
        var v = value
        for (i in 0 until 8) { out[31 - i] = (v and 0xFF).toByte(); v = v ushr 8 }
        return out
    }

    /** bytes32 from hex: exactly 32 bytes, right-padded if short. */
    /**
     * A `bytes32` word from hex.
     *
     * READ THIS BEFORE MAKING [hexToBytes] LENIENT. This function's safety on
     * untrusted input is INCIDENTAL, not designed. A credential id reaching the
     * verifier comes from a scanned presentation or badge, so it is whatever the
     * person holding the QR chose. What saves us is that [hexToBytes] uses
     * `digitToInt(16)`, which THROWS on a non-hex character, and every call site
     * here is inside a `runCatching` whose null result maps to
     * [OnChainTier.Unknown]. So a malformed cid reports "could not check" today.
     *
     * Change `digitToInt` to anything that returns a default, or add a
     * `?: ByteArray(0)` style fallback, and this silently becomes the zero word.
     * The chain then gets a well-formed `isRevoked(did, 0x00..00)`, the registry
     * has no such credential, and it answers false, which renders as a green "not
     * revoked" tier for a credential nobody checked. That is not hypothetical:
     * the same encoder written with a lenient hex helper shipped exactly that
     * defect, which is why this comment exists rather than a tidier parser.
     */
    private fun bytes32(hex: String): ByteArray {
        val d = hexToBytes(hex)
        return when {
            d.size == 32 -> d
            d.size > 32 -> d.copyOfRange(0, 32)
            else -> d + ByteArray(32 - d.size)
        }
    }

    /** Dynamic string tail: length word + UTF-8 bytes + zero pad to 32. */
    private fun stringTail(s: String): ByteArray {
        val bytes = s.toByteArray(Charsets.UTF_8)
        val pad = (32 - bytes.size % 32) % 32
        return word(bytes.size.toLong()) + bytes + ByteArray(pad)
    }

    private fun decodeBool(hexResult: String): Boolean? {
        val d = hexToBytes(hexResult)
        if (d.size < 32) return null
        return d.copyOfRange(d.size - 32, d.size).any { it.toInt() != 0 }
    }

    /** First `bytes` of a (bytes,bytes) return (the ML-DSA pubkey). */
    private fun decodeFirstBytes(hexResult: String): ByteArray? {
        val d = hexToBytes(hexResult)
        if (d.size < 32) return null
        val off = beInt(d, 0)
        if (d.size < off + 32) return null
        val len = beInt(d, off)
        val start = off + 32
        if (d.size < start + len) return null
        return d.copyOfRange(start, start + len)
    }

    /** Read the low 4 bytes of the 32-byte word at [wordOffset] as an Int. */
    private fun beInt(d: ByteArray, wordOffset: Int): Int {
        var v = 0L
        for (i in (wordOffset + 24) until (wordOffset + 32)) v = (v shl 8) or (d[i].toLong() and 0xFF)
        return v.toInt()
    }

    private fun hexToBytes(hex: String): ByteArray {
        var s = if (hex.startsWith("0x") || hex.startsWith("0X")) hex.substring(2) else hex
        if (s.length % 2 != 0) s = "0$s"
        return ByteArray(s.length / 2) { ((s[it * 2].digitToInt(16) shl 4) or s[it * 2 + 1].digitToInt(16)).toByte() }
    }
}
