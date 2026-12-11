// Receive a verified credential from an issuer, the Android analog of the iOS
// ReceiveView. The user scans (or pastes) an issuer pickup URL; the orchestrator
// polls it (ADR-0022 batch-anchor window) and imports the credential when the
// issuer's batch flushes. This screen owns only the scan / paste / status UI;
// the poll + import logic is the suspending [receive] lambda.

package com.elabify.app.maknoon.ui.identity

import com.elabify.app.maknoon.ui.common.userMessage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.elabify.app.maknoon.R
import com.elabify.app.maknoon.ui.miniapp.MiniAppQrScanner
import com.elabify.app.maknoon.ui.miniapp.QrPhotoPickerButton
import com.elabify.app.maknoon.ui.theme.Spacing
import com.elabify.app.maknoon.ui.settings.KnownIssuersStore
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.QrCode2

private sealed interface ReceivePhase {
    data object Scan : ReceivePhase
    data object Manual : ReceivePhase
    data class Working(val status: String) : ReceivePhase
    data object Done : ReceivePhase
    data class Error(val message: String) : ReceivePhase
}

/**
 * @param receive polls the pickup URL and imports the credential; reports
 *   progress via the callback and throws on error / timeout.
 * @param onReceived called once a credential has been imported.
 * @param onClose dismiss without receiving.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiveCredentialScreen(
    receive: suspend (pickupUrl: String, onStatus: (String) -> Unit) -> Unit,
    onReceived: () -> Unit,
    onClose: () -> Unit,
    holderDid: String? = null,
) {
    // Issuance usually needs the holder's wallet id BEFORE a pickup QR exists,
    // and that exchange happens at the same desk, so both directions of the
    // scan live on one screen.
    var showWalletIdQr by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val receiveFailedMsg = stringResource(R.string.identity_could_not_receive_credential)
    var phase by remember { mutableStateOf<ReceivePhase>(ReceivePhase.Scan) }
    var manualUrl by remember { mutableStateOf("") }
    var pickupUrl by remember { mutableStateOf<String?>(null) }
    var photoNoQr by remember { mutableStateOf(false) }

    // Trust gate, matching iOS ReceiveView. A pickup URL whose host is not in
    // the known-issuers allow-list must not be contacted at all until the
    // holder says so: anything served from that URL is delivered into their
    // identity. Android reached the network first and asked nothing.
    val knownIssuers = remember { KnownIssuersStore(context) }
    var pendingUntrustedUrl by remember { mutableStateOf<String?>(null) }
    // Host fetched under one-time trust, kept so a successful pickup can offer
    // to remember it. Without that offer the credential is orphaned: every
    // later operation on it asks the known issuers, this host is not among
    // them, and the wallet answers "no issuer recognises this credential".
    var oneTimeTrustHost by remember { mutableStateOf<String?>(null) }
    var showRememberIssuer by remember { mutableStateOf(false) }

    fun hostOf(url: String): String? = runCatching {
        java.net.URI(url).host
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    fun isTrusted(url: String): Boolean {
        val h = hostOf(url)?.lowercase() ?: return false
        return knownIssuers.hosts.any { it.substringBefore(':').lowercase() == h }
    }

    fun beginFetch(url: String) {
        pickupUrl = url
        phase = ReceivePhase.Working(context.getString(R.string.identity_contacting_issuer))
    }

    fun start(url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        if (isTrusted(trimmed)) {
            beginFetch(trimmed)
        } else {
            pendingUntrustedUrl = trimmed
        }
    }

    pendingUntrustedUrl?.let { url ->
        val host = hostOf(url) ?: stringResource(R.string.anchors_this_issuer)
        AlertDialog(
            onDismissRequest = { pendingUntrustedUrl = null },
            title = { Text(stringResource(R.string.receive_trust_issuer_title, host)) },
            text = { Text(stringResource(R.string.receive_trust_issuer_body, host)) },
            confirmButton = {
                TextButton(onClick = {
                    knownIssuers.add(url)
                    pendingUntrustedUrl = null
                    beginFetch(url)
                }) { Text(stringResource(R.string.receive_always_trust)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingUntrustedUrl = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                    TextButton(onClick = {
                        oneTimeTrustHost = hostOf(url)
                        pendingUntrustedUrl = null
                        beginFetch(url)
                    }) { Text(stringResource(R.string.receive_trust_once)) }
                }
            },
        )
    }

    if (showRememberIssuer) {
        val host = oneTimeTrustHost ?: stringResource(R.string.anchors_this_issuer)
        AlertDialog(
            onDismissRequest = { showRememberIssuer = false; oneTimeTrustHost = null; onReceived() },
            title = { Text(stringResource(R.string.receive_remember_issuer_title, host)) },
            text = { Text(stringResource(R.string.receive_remember_issuer_body)) },
            confirmButton = {
                TextButton(onClick = {
                    oneTimeTrustHost?.let { knownIssuers.add(it) }
                    showRememberIssuer = false
                    oneTimeTrustHost = null
                    onReceived()
                }) { Text(stringResource(R.string.receive_remember_issuer)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showRememberIssuer = false
                    oneTimeTrustHost = null
                    onReceived()
                }) { Text(stringResource(R.string.receive_not_now)) }
            },
        )
    }

    if (pickupUrl != null && phase is ReceivePhase.Working) {
        LaunchedEffect(pickupUrl) {
            try {
                receive(pickupUrl!!) { msg -> phase = ReceivePhase.Working(msg) }
                phase = ReceivePhase.Done
            } catch (e: Throwable) {
                phase = ReceivePhase.Error(e.userMessage(context, fallback = receiveFailedMsg))
            }
        }
    }

    if (phase is ReceivePhase.Done) {
        LaunchedEffect(Unit) {
            // Offer AFTER the pickup succeeded: a host that has served a valid
            // credential has shown more than one that merely claims it will.
            val host = oneTimeTrustHost
            if (host != null && !isTrusted("https://$host")) {
                showRememberIssuer = true
            } else {
                onReceived()
            }
        }
    }

    if (showWalletIdQr && holderDid != null) {
        WalletIdQrSheet(did = holderDid, onDismiss = { showWalletIdQr = false })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.identity_receive_credential)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_cancel))
                    }
                },
                actions = {
                    if (holderDid != null) {
                        IconButton(onClick = { showWalletIdQr = true }) {
                            Icon(
                                Icons.Filled.QrCode2,
                                contentDescription = stringResource(R.string.my_wallet_id),
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            when (val p = phase) {
                is ReceivePhase.Scan -> {
                    Text(
                        stringResource(R.string.identity_scan_qr_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    MiniAppQrScanner(
                        continuous = false,
                        onCode = { code -> start(code) },
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)),
                    )
                    if (photoNoQr) {
                        Text(
                            stringResource(R.string.identity_no_qr_in_photo),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                    // Parity with iOS: pick a QR from the photo library.
                    QrPhotoPickerButton(
                        onCode = { photoNoQr = false; start(it) },
                        onNoQr = { photoNoQr = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { phase = ReceivePhase.Manual }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.identity_paste_pickup_url_instead))
                    }
                    OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }

                is ReceivePhase.Manual -> {
                    OutlinedTextField(
                        value = manualUrl,
                        onValueChange = { manualUrl = it },
                        label = { Text(stringResource(R.string.identity_pickup_url)) },
                        placeholder = { Text(stringResource(R.string.identity_pickup_url_placeholder)) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { start(manualUrl) },
                        enabled = manualUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.identity_fetch_credential)) }
                    OutlinedButton(onClick = { phase = ReceivePhase.Scan }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.identity_scan_qr_instead))
                    }
                }

                is ReceivePhase.Working -> {
                    Spacer(Modifier.size(Spacing.xl))
                    CircularProgressIndicator()
                    Text(p.status, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    Text(
                        stringResource(R.string.identity_anchoring_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

                is ReceivePhase.Done -> {
                    Spacer(Modifier.size(Spacing.xl))
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                    Text(stringResource(R.string.identity_credential_received), style = MaterialTheme.typography.titleMedium)
                }

                is ReceivePhase.Error -> {
                    Spacer(Modifier.size(Spacing.xl))
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(48.dp))
                    Text(stringResource(R.string.identity_couldnt_receive), style = MaterialTheme.typography.titleMedium)
                    Text(p.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Button(onClick = { phase = ReceivePhase.Scan }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.common_try_again)) }
                }
            }
        }
    }
}
