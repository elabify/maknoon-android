package com.elabify.musnad.present

// Which chain a credential is presented and verified on.
//
// Four things have an opinion about this and they do not always agree:
//
//   1. the verifier, via `filter.networks` in its request ("I can only read
//      Base and Ethereum")
//   2. the credential, via the chains it is actually anchored on
//   3. this build, via the chains it has registries and an RPC for
//   4. the holder, via their configured preference
//
// This resolves the four into one chain, or into a reason why none works.
// The reason is load-bearing: "the verifier only accepts Base, and this
// credential is anchored on Sepolia" is something a person can act on, and
// "verification failed" is not.
//
// Port of demo-web-app/react/src/shared/NetworkSelection.ts. The shared
// contract is elabify-core/test-vectors/network-selection.kat.json, copied
// into the test resources, so the three surfaces cannot drift on which
// ledger a credential gets checked against.

/** Why a chain was chosen, or why none was. `wire` matches the KAT corpus. */
enum class NetworkSelectionReason(val wire: String) {
    /** The holder's configured network survived every filter. */
    PREFERRED("preferred"),

    /** The verifier named it and the holder expressed no usable preference. */
    REQUESTED("requested"),

    /** It was the first usable option; no preference applied. */
    ONLY_OPTION("only-option"),

    /** The credential carries no anchors at all. */
    NO_ANCHORS("no-anchors"),

    /** The verifier's clause excludes every chain this credential is anchored on. */
    NONE_REQUESTED_BY_VERIFIER("none-requested-by-verifier"),

    /** A chain was permitted, but this build cannot read any permitted chain. */
    NONE_REACHABLE("none-reachable"),

    /** The clause uses a mode we do not understand, so we refuse to guess. */
    UNSUPPORTED_CLAUSE("unsupported-clause"),
}

/** The chain to use (null when none is usable) and why. */
data class NetworkSelection(
    val chain: String?,
    val reason: NetworkSelectionReason,
)

object NetworkSelector {

    /**
     *  CAIP-2 ids are compared case-insensitively. The spec's namespace is
     *  lowercase, but requests are written by hand and by other vendors, and
     *  rejecting "EIP155:8453" would be a parsing opinion dressed up as a
     *  security decision.
     *
     *  Locale.ROOT, deliberately: the default locale would fold a dotted I in
     *  Turkish and quietly stop matching "eip155:".
     */
    private fun norm(s: String): String = s.trim().lowercase(java.util.Locale.ROOT)

    /**
     *  Resolve the chain to present/verify on.
     *
     *  @param requested the verifier's `filter.networks`; null means no constraint
     *  @param anchors   CAIP-2 chains this credential is anchored on, in its own order
     *  @param reachable CAIP-2 chains this build can actually read
     *  @param preferred the holder's configured network, if any
     */
    fun select(
        requested: VerifierFilterClause?,
        anchors: List<String>,
        reachable: List<String>,
        preferred: String?,
    ): NetworkSelection {
        // Order comes from the credential, so two platforms given the same
        // input pick the same chain. Deduped because an anchor list may
        // legitimately repeat a chain (several batches, same ledger) and that
        // must not change which chain wins.
        val seen = LinkedHashSet<String>()
        val candidates = ArrayList<String>()
        for (a in anchors) {
            val k = norm(a)
            if (k.isNotEmpty() && seen.add(k)) candidates.add(a)
        }
        if (candidates.isEmpty()) {
            return NetworkSelection(null, NetworkSelectionReason.NO_ANCHORS)
        }

        // 1. What the verifier will accept.
        val permitted: List<String> = when {
            // Absent and wildcard are the same thing in effect. Every request
            // written before this clause existed means exactly this.
            requested == null || requested.mode == "wildcard" -> candidates

            // A missing or empty list is an empty allow-list, NOT a wildcard.
            // The opposite reading would turn a verifier that accidentally
            // sent no list into one that accepts every chain, which is the
            // wrong direction to fail.
            requested.mode == "allow" -> {
                val allow = (requested.list ?: emptyList()).map(::norm).toHashSet()
                candidates.filter { norm(it) in allow }
            }

            // Fail closed. A mode we do not understand is still a constraint,
            // and guessing would present on a chain the verifier may refuse.
            else -> return NetworkSelection(null, NetworkSelectionReason.UNSUPPORTED_CLAUSE)
        }
        if (permitted.isEmpty()) {
            return NetworkSelection(null, NetworkSelectionReason.NONE_REQUESTED_BY_VERIFIER)
        }

        // 2. What this build can actually read. Distinguished from the step
        //    above so the holder can tell "the verifier refuses this" from
        //    "this app cannot check it", which have different fixes.
        val canRead = reachable.map(::norm).toHashSet()
        val usable = permitted.filter { norm(it) in canRead }
        if (usable.isEmpty()) {
            return NetworkSelection(null, NetworkSelectionReason.NONE_REACHABLE)
        }

        // 3. The holder's preference, as a tiebreak and never an override.
        if (!preferred.isNullOrEmpty()) {
            val want = norm(preferred)
            val hit = usable.firstOrNull { norm(it) == want }
            if (hit != null) return NetworkSelection(hit, NetworkSelectionReason.PREFERRED)
        }

        // 4. Otherwise the first usable one. Attributed to the verifier when it
        //    actually named a set, so the UI can say who decided.
        val narrowed = requested != null && requested.mode == "allow"
        return NetworkSelection(
            usable[0],
            if (narrowed) NetworkSelectionReason.REQUESTED else NetworkSelectionReason.ONLY_OPTION,
        )
    }
}
