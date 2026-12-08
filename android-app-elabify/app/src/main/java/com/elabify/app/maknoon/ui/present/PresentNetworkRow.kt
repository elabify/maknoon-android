// "Checked on Base" under the verifier summary, and when no chain works, the
// reason why in a sentence the holder can act on.
//
// Port of the iOS PresentView.networkRow / NetworkSelector.explain pair. The
// selection itself lives in the SDK (com.elabify.musnad.present.NetworkSelector,
// shared KAT corpus with iOS and React); only the wording is here, because the
// SDK has no string resources and must not grow a dependency on them.
//
// A silent failure here is the bug this row exists to prevent: the share would
// simply not verify, and the holder would have no idea the verifier and the
// credential disagreed about where to look.

package com.elabify.app.maknoon.ui.present

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.elabify.app.maknoon.R
import com.elabify.app.maknoon.ui.settings.VerificationPreferences
import com.elabify.app.maknoon.ui.theme.MaknoonColors
import com.elabify.app.maknoon.ui.theme.Spacing
import com.elabify.app.maknoon.ui.wallet.ethereum.EthereumStores
import com.elabify.musnad.present.NetworkSelection
import com.elabify.musnad.present.NetworkSelectionReason
import com.elabify.musnad.present.NetworkSelector
import com.elabify.musnad.present.RegistryConfig
import com.elabify.musnad.present.VerifierFilterClause
import com.elabify.musnad.wallet.ethereum.EthereumNetwork

/**
 * CAIP-2 chains this build can actually read a credential on: it needs both
 * pinned registries and an RPC. Offering a chain we have one but not the other
 * for is how a verification ends up "unknown" with nothing to tell the holder.
 */
@Composable
fun reachableVerificationChains(): List<String> {
    val context = LocalContext.current
    val settings = EthereumStores.settings(context)
    return RegistryConfig.pinnedChains.filter { caip2 ->
        val chainId = caip2.removePrefix("eip155:").toLongOrNull() ?: return@filter false
        val net = EthereumNetwork.fromChainId(chainId) ?: return@filter false
        settings.rpcURL(net).isNotBlank()
    }
}

/**
 * Which network this credential will actually be checked on, resolving the
 * verifier's request against the credential's anchors, what this build can
 * read, and the holder's configured preference.
 */
@Composable
fun rememberNetworkSelection(
    requested: VerifierFilterClause?,
    anchorChains: List<String>,
): NetworkSelection = NetworkSelector.select(
    requested = requested,
    anchors = anchorChains,
    reachable = reachableVerificationChains(),
    preferred = VerificationPreferences.identityChain,
)

/** The human sentence for a selection that resolved to no chain, or null. */
@Composable
fun networkSelectionExplanation(
    selection: NetworkSelection,
    requested: VerifierFilterClause?,
): String? {
    if (selection.chain != null) return null
    return when (selection.reason) {
        NetworkSelectionReason.NO_ANCHORS ->
            stringResource(R.string.present_net_no_anchors)
        NetworkSelectionReason.NONE_REQUESTED_BY_VERIFIER -> {
            val list = requested?.list.orEmpty().joinToString(", ") { RegistryConfig.chainLabel(it) }
            if (list.isEmpty()) stringResource(R.string.present_net_none_requested)
            else stringResource(R.string.present_net_only_accepts, list)
        }
        NetworkSelectionReason.NONE_REACHABLE ->
            stringResource(R.string.present_net_none_reachable)
        NetworkSelectionReason.UNSUPPORTED_CLAUSE ->
            stringResource(R.string.present_net_unsupported_clause)
        else -> null
    }
}

/** Says which ledger this will be checked on, or why none works. */
@Composable
fun PresentNetworkRow(
    requested: VerifierFilterClause?,
    anchorChains: List<String>,
) {
    val selection = rememberNetworkSelection(requested, anchorChains)
    val chain = selection.chain
    if (chain != null) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Icon(
                Icons.Filled.Link,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Text(
                stringResource(R.string.present_checked_on, RegistryConfig.chainLabel(chain)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (selection.reason == NetworkSelectionReason.REQUESTED) {
                Text(
                    stringResource(R.string.present_verifier_choice),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }
    val why = networkSelectionExplanation(selection, requested) ?: return
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Icon(
            Icons.Filled.WarningAmber,
            contentDescription = null,
            tint = MaknoonColors.warning,
            modifier = Modifier.size(14.dp),
        )
        Text(
            why,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
