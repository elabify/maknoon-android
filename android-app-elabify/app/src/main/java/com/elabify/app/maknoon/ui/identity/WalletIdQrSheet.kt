package com.elabify.app.maknoon.ui.identity

// The holder's wallet id as a QR, so an issuer can read it at a desk instead of
// transcribing 45 characters of hex by hand. Mirrors iOS WalletIDQRSheet.swift.
//
// The payload is the BARE DID string, deliberately: any phone camera or USB
// barcode scanner yields plain text the operator pastes into the issuer
// console. A custom maknoon:// URI would make a desk scanner type a URL the
// console cannot use, and a resolver URL would put the holder's identifier in
// someone's server logs for no gain. Nothing is fetched to render this.
//
// The wallet id is a pseudonymous public-key fingerprint already handed to
// every issuer the holder deals with, so showing it is not a disclosure
// step-change. It IS a stable correlatable handle, so it is shown only on
// request, never on an always-on surface.

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.elabify.app.maknoon.R
import com.elabify.app.maknoon.ui.MaxBrightness
import com.elabify.app.maknoon.ui.components.CopyableIdRow
import com.elabify.app.maknoon.ui.components.QrCode
import com.elabify.app.maknoon.ui.components.truncatedDid
import com.elabify.app.maknoon.ui.theme.Spacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletIdQrSheet(did: String, onDismiss: () -> Unit) {
    MaxBrightness()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg)
                .padding(bottom = Spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            Text(
                stringResource(R.string.wallet_id),
                style = MaterialTheme.typography.titleMedium,
            )
            // Always light behind a QR: inverted in dark mode many scanners
            // refuse to read it.
            Surface(color = Color.White, shape = RoundedCornerShape(14.dp)) {
                QrCode(
                    content = did,
                    modifier = Modifier.padding(16.dp).size(260.dp),
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                CopyableIdRow(
                    title = stringResource(R.string.wallet_id),
                    value = did,
                    display = truncatedDid(did),
                    modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                )
            }
            Text(
                stringResource(R.string.wallet_id_qr_explain),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
