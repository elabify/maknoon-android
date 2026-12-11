// The retail passport detail (Android mirror of iOS PassportCardDetailView,
// ADR-0039): one navy hero card merging the scanned chip with its pinned-network
// anchors. Replaces IDDocumentDetailScreen as the primary passport screen; the
// technical table + management actions move behind "Advanced options" (the
// existing IDDocumentDetailScreen, reached via onAdvanced).
//
// Pure display + callbacks: the caller (IdentityScreen) wires Show QR to the
// existing present flow, Share to a share intent, and Advanced to the detail
// screen. Dates render ISO 8601 (YYYY-MM-DD); the genuine seal shows green
// "Verified" for a full CSCA-verified chip and blue "Genuine" for a chip whose
// signer just isn't in the on-device trust list.

package com.elabify.app.maknoon.ui.iddocument

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContactPage
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QuestionMark
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.fragment.app.FragmentActivity
import com.elabify.app.maknoon.R
import com.elabify.app.maknoon.iddocument.IDDocument
import com.elabify.app.maknoon.iddocument.PassiveAuthResult
import com.elabify.app.maknoon.ui.components.CardPalette
import com.elabify.app.maknoon.ui.identity.LedgerUpgrade
import com.elabify.musnad.present.AnchorEntry
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.launch
import com.elabify.app.maknoon.ui.components.CopyableIdRow
import androidx.compose.material3.HorizontalDivider

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassportCardDetailScreen(
    document: IDDocument,
    photo: ImageBitmap?,
    anchors: List<AnchorEntry>,
    /** The credential these anchors belong to. Scopes the new-networks
     *  action to this one card: acting across every credential the holder
     *  owns would re-mint, and pay gas for, cards nobody asked about. */
    credentialId: String?,
    passiveAuth: PassiveAuthResult?,
    canShowQr: Boolean,
    onShowQr: () -> Unit,
    onShare: () -> Unit,
    onAdvanced: () -> Unit,
    onBack: () -> Unit,
    passiveAuthRunning: Boolean = false,
) {
    // FLAG_SECURE for the lifetime of this screen: the passport photo and all
    // personal fields must not leak into a screenshot, screen recording, or the
    // recents thumbnail. Cleared on dispose so navigating away (e.g. to the QR
    // present route) restores normal behavior.
    // LocalActivity, not a LocalContext cast: see the note in
    // IDDocumentDetailScreen. The cast fails silently behind any ContextWrapper and
    // FLAG_SECURE would then never be set, exposing the passport photo and every
    // personal field to screenshots and the recents thumbnail.
    val secureWindow = LocalActivity.current?.window
    DisposableEffect(secureWindow) {
        secureWindow?.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { secureWindow?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.passport_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            HeroCard(document, photo, anchors, credentialId, passiveAuth, passiveAuthRunning)

            Button(
                onClick = onShowQr,
                enabled = canShowQr,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.passport_share_qr))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onShare, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.passport_action_share))
                }
                OutlinedButton(onClick = onAdvanced, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.passport_action_advanced))
                }
            }
        }
    }
}

@Composable
private fun HeroCard(
    doc: IDDocument,
    photo: ImageBitmap?,
    anchors: List<AnchorEntry>,
    credentialId: String?,
    passiveAuth: PassiveAuthResult?,
    passiveAuthRunning: Boolean = false,
) {
    val palette = CardPalette.forSchema("elabify://schema/global/passport/v1")
    val fg = palette.foreground
    val shape = RoundedCornerShape(22.dp)
    // In-app privacy mask. Defaults to ON (blurred) each time the passport opens:
    // the photo + all personal fields are blurred until the holder taps the
    // eyeball. VIEW-ONLY: never affects the Share image or QR (PassportShare
    // draws its own bitmap independently of this card).
    var revealed by remember { mutableStateOf(false) }
    val maskBlur = if (revealed) 0.dp else 9.dp
    // Pulse the eyeball while masked so it reads as the "tap to reveal" control.
    val pulse = rememberInfiniteTransition(label = "eyePulse")
    val eyeAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
        label = "eyeAlpha",
    )
    // The launcher icon is an adaptive-icon XML, which painterResource cannot
    // load (it supports vectors / raster only). Render it to a bitmap instead.
    val context = LocalContext.current
    val maknoonLogo = remember {
        ContextCompat.getDrawable(context, R.mipmap.ic_launcher)?.toBitmap()?.asImageBitmap()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.brush)
            .border(0.5.dp, fg.copy(alpha = 0.08f), shape)
            .padding(15.dp),
    ) {
        // header: passport icon + "Passport" + version chip ... Maknoon logo
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ContactPage, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.passport_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = fg)
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text("v${doc.schemaVersion}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg)
            }
            Spacer(Modifier.weight(1f))
            // Privacy toggle, immediately left of the Maknoon logo. Off (eye with
            // slash) = blurred, the default; tap to reveal the underlying data.
            IconButton(onClick = { revealed = !revealed }, modifier = Modifier.size(28.dp)) {
                Icon(
                    if (revealed) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    contentDescription = stringResource(
                        if (revealed) R.string.passport_hide_details else R.string.passport_show_details,
                    ),
                    tint = fg.copy(alpha = if (revealed) 1f else eyeAlpha),
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            maknoonLogo?.let { logo ->
                Image(
                    bitmap = logo,
                    contentDescription = "Maknoon",
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .border(0.5.dp, fg.copy(alpha = 0.25f), RoundedCornerShape(6.dp)),
                )
            }
        }

        // issuer + passport number
        Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Top) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                flagEmoji(doc.issuingAuthority).takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 13.sp) }
                Text(stringResource(R.string.passport_issued_by, issuerCode(doc.issuingAuthority)), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg)
            }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                // Label stays visible; only the value is blurred.
                Text(stringResource(R.string.passport_number_label), fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = fg.copy(alpha = 0.7f))
                Text(doc.documentNumber, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = fg, modifier = Modifier.blur(maskBlur))
            }
        }

        // photo + fields
        Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .width(88.dp)
                    .height(108.dp)
                    .blur(maskBlur)
                    .clip(RoundedCornerShape(11.dp))
                    .background(fg.copy(alpha = 0.12f))
                    .border(0.5.dp, fg.copy(alpha = 0.3f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (photo != null) {
                    Image(bitmap = photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().height(108.dp))
                } else {
                    Text(monogram(doc), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = fg.copy(alpha = 0.8f))
                }
            }
            // Revealed: SelectionContainer so the holder can long-press to select +
            // copy any attribute value (iOS textSelection parity). Masked: a plain
            // blurred Box (no selection, so a blurred value can't be copied out).
            if (revealed) {
                SelectionContainer(modifier = Modifier.weight(1f)) { PassportFields(doc, fg, masked = false) }
            } else {
                // No SelectionContainer while masked, so the blurred values can't
                // be selected/copied; only the values blur, labels stay visible.
                Box(modifier = Modifier.weight(1f)) { PassportFields(doc, fg, masked = true) }
            }
        }

        Box(Modifier.fillMaxWidth().padding(vertical = 9.dp).height(1.dp).background(fg.copy(alpha = 0.16f)))

        GenuineSeal(passiveAuth, fg, passiveAuthRunning)

        // Production chains always; testnet pins (Sepolia, Base Sepolia) only when
        // the holder opted in (Settings, Identity, Advanced, "Show testnet
        // anchors"). The credential itself always shows (ADR-0040 / ADR-0043).
        val showTestnet = com.elabify.app.maknoon.ui.settings.TestnetAnchorSettings.showTestnetAnchors
        // `|| showTestnet` alone, NOT `&& chainIsTestnet(...)`. An anchor on a
        // chain the app does not recognise satisfied neither arm and was
        // invisible in both modes: Pharos and HashKey anchors landed on chain
        // and never appeared. Any chain added from now on shows under the
        // toggle without needing an app release first.
        // Sorted, so the strip is identical on every device holding this
        // credential: the issuer returns anchors in batch-landing order, which
        // is a race between chains.
        val shownAnchors =
            sortedAnchorsForDisplay(anchors.filter { isProductionChain(it.chain) || showTestnet })
        // Rendered even with nothing to show. A credential with no visible
        // anchor is the one that most needs the networks sheet, and gating the
        // strip on a non-empty list made that case the only one with no way in.
        Spacer(Modifier.height(9.dp))
        PinnedStrip(shownAnchors, anchors, credentialId, fg)
    }
}

// iOS Text packs label + value tightly (no extra leading); Android Text adds
// includeFontPadding + loose line height by default, which inflates the gap.
// Trim both so the label sits right above the value like iOS.
private val TightText = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
)

/** The personal-attribute column (surname … place of birth). Extracted so the
 *  masked path can render it inside a blurred, non-selectable Box and the
 *  revealed path inside a SelectionContainer. */
@Composable
private fun PassportFields(doc: IDDocument, fg: Color, masked: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Field(stringResource(R.string.passport_field_surname), cleanName(doc.latinSurname ?: doc.surname), fg, masked)
        Field(stringResource(R.string.passport_field_given_names), cleanName(doc.latinGivenNames ?: doc.givenNames), fg, masked)
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Field(stringResource(R.string.passport_field_nationality), issuerCode(doc.nationality), fg, masked)
            doc.sex?.takeIf { it.isNotEmpty() }?.let { Field(stringResource(R.string.passport_field_sex), it.uppercase(), fg, masked) }
            Field(stringResource(R.string.passport_field_dob), isoDate(doc.dateOfBirth, DateKind.BIRTH), fg, masked)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Field(stringResource(R.string.passport_field_issued), issueDate(doc.dg12) ?: "—", fg, masked)
            Field(stringResource(R.string.passport_field_expires), isoDate(doc.dateOfExpiry, DateKind.EXPIRY), fg, masked)
        }
        doc.formattedPlaceOfBirth?.takeIf { it.isNotEmpty() }?.let { Field(stringResource(R.string.passport_field_place_of_birth), it, fg, masked) }
    }
}

@Composable
private fun Field(label: String, value: String, fg: Color, masked: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        // The attribute label stays visible; only the value is blurred.
        Text(
            label,
            fontSize = 9.sp,
            lineHeight = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg.copy(alpha = 0.7f),
            style = TightText,
        )
        Text(
            value,
            fontSize = 15.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            style = TightText,
            modifier = Modifier.blur(if (masked) 9.dp else 0.dp),
        )
    }
}

@Composable
private fun GenuineSeal(r: PassiveAuthResult?, fg: Color, running: Boolean = false) {
    // While the check is in flight on first open and no result exists yet, show
    // a neutral "Checking…" state instead of a premature "Not verified".
    if (running && r == null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = fg)
            Text(stringResource(R.string.passport_seal_checking), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = fg)
        }
        return
    }
    // Green "Verified" for a full CSCA-verified chip; blue "Genuine" for a
    // genuine chip whose signer isn't in the on-device trust list; red on a
    // real failure; grey when not yet run. Mirrors iOS genuineState.
    val (label, color, verified) = when (r?.status) {
        PassiveAuthResult.Status.VERIFIED -> Triple(stringResource(R.string.passport_seal_verified), Color(0xFF34D399), true)
        PassiveAuthResult.Status.INTEGRITY_ONLY -> Triple(stringResource(R.string.passport_seal_genuine), Color(0xFF3B82F6), true)
        PassiveAuthResult.Status.FAILED -> Triple(stringResource(R.string.passport_seal_failed), Color(0xFFF87171), false)
        else -> Triple(stringResource(R.string.passport_seal_unverified), Color.Gray, false)
    }
    var showChipFacts by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.clickable { showChipFacts = true },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier.size(21.dp).clip(CircleShape).background(color),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (verified) Icons.Filled.Check else if (r?.status == PassiveAuthResult.Status.FAILED) Icons.Filled.Close else Icons.Filled.QuestionMark,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = fg)
        // Info affordance so the badge reads as tappable ("what was checked").
        Icon(
            Icons.Filled.Info,
            contentDescription = stringResource(R.string.passport_facts_title),
            tint = fg.copy(alpha = 0.7f),
            modifier = Modifier.size(15.dp),
        )
    }
    if (showChipFacts) {
        ChipFactsDialog(r) { showChipFacts = false }
    }
}

/// The single seal broken into the individual facts it stands for, so the badge
/// never implies the holder was matched to the live person. Mirrors iOS
/// PassportCardDetailView.chipFacts (ADR-0069): signature validity + tracing to
/// a national passport authority, with no "holder match" line.
private enum class ChipFactState { OK, NEUTRAL, FAIL }

@Composable
private fun ChipFactsDialog(r: PassiveAuthResult?, onDismiss: () -> Unit) {
    val (sigValid, tracesAuthority) = when (r?.status) {
        PassiveAuthResult.Status.VERIFIED -> ChipFactState.OK to ChipFactState.OK
        // Validly signed, but the national signer isn't confirmed on this device
        // (expired, or its CSCA isn't in the on-device trust list).
        PassiveAuthResult.Status.INTEGRITY_ONLY -> ChipFactState.OK to ChipFactState.NEUTRAL
        PassiveAuthResult.Status.FAILED -> ChipFactState.FAIL to ChipFactState.FAIL
        else -> ChipFactState.NEUTRAL to ChipFactState.NEUTRAL
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_ok)) }
        },
        title = { Text(stringResource(R.string.passport_facts_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ChipFactRow(stringResource(R.string.passport_fact_signature), sigValid)
                ChipFactRow(stringResource(R.string.passport_fact_authority), tracesAuthority)
            }
        },
    )
}

@Composable
private fun ChipFactRow(label: String, state: ChipFactState) {
    val (icon, tint, desc) = when (state) {
        ChipFactState.OK -> Triple(Icons.Filled.Check, Color(0xFF34D399), "ok")
        ChipFactState.FAIL -> Triple(Icons.Filled.Close, Color(0xFFF87171), "failed")
        ChipFactState.NEUTRAL -> Triple(Icons.Filled.Remove, Color.Gray, "not checked")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = desc, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PinnedStrip(anchors: List<AnchorEntry>, allAnchors: List<AnchorEntry>, credentialId: String?, fg: Color) {
    var showAll by remember { mutableStateOf(false) }
    if (showAll) {
        ModalBottomSheet(
            onDismissRequest = { showAll = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            // The testnet toggle applies here too, but the sheet is told how
            // many it removed: a credential anchored only on test networks
            // must not read as anchored on nothing.
            AnchorListSheet(
                anchors,
                hiddenCount = allAnchors.size - anchors.size,
                credentialId = credentialId,
                onReplaced = { showAll = false },
            )
        }
    }
    val primary = anchors.firstOrNull()
    val explorer = primary?.let { explorerUrl(it.chain, it.registry) }
    val uriHandler = LocalUriHandler.current
    val linkColor = Color(0xFF9DC0FF)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(fg.copy(alpha = 0.07f))
            .border(1.dp, fg.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (explorer != null) {
            // A real hyperlink: accent colour + underline, opening the registry
            // contract on the chain's block explorer.
            Row(
                modifier = Modifier.clickable { uriHandler.openUri(explorer) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Filled.Link, contentDescription = null, tint = linkColor, modifier = Modifier.size(13.dp))
                Text(
                    stringResource(R.string.passport_pinned_registry),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                )
                Text("↗", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = linkColor)
            }
        } else {
            Text(stringResource(R.string.passport_pinned_registry), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = fg)
        }
        Spacer(Modifier.weight(1f))
        // The whole cluster is the tap target, not just the "+N" bubble: the
        // holder's question is "which networks?", and that question is just as
        // reasonable when all of them happen to fit.
        Row(
            modifier = Modifier.clickable { showAll = true },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (anchors.isEmpty()) {
                Text(
                    stringResource(R.string.anchors_networks_label),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                )
                Text("›", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg.copy(alpha = 0.6f))
            } else {
                anchors.take(3).forEachIndexed { idx, a ->
                    ChainChip(a.chain, pinned = idx == 0, fg = fg)
                }
                if (anchors.size > 3) {
                    Box(
                        modifier = Modifier.size(22.dp).clip(CircleShape).background(fg.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+${anchors.size - 3}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = fg)
                    }
                }
            }
        }
    }
        // The credential id sits with the registry link because together they
        // answer one question: which record on that registry is this card?
        if (credentialId != null) {
            HorizontalDivider(color = fg.copy(alpha = 0.14f))
            CopyableIdRow(
                title = stringResource(R.string.credential_id_label),
                value = credentialId,
                tint = fg,
            )
        }
    }
}

@Composable
private fun ChainChip(chain: String, pinned: Boolean, fg: Color) {
    val res = chainDrawable(chain)
    val ring = if (pinned) Color(0xFFF5C542) else Color.White.copy(alpha = 0.25f)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.White)
                .border(if (pinned) 2.dp else 1.dp, ring, CircleShape)
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (res != null) {
                Image(painter = painterResource(res), contentDescription = chain, modifier = Modifier.fillMaxWidth())
            } else {
                Text(chain.take(1).uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Black)
            }
        }
        if (chainIsTestnet(chain)) {
            // A small red rounded-rect label naming the testnet (e.g. "Sepolia"),
            // mirroring the iOS pill so a testnet anchor never reads as production
            // trust.
            Text(
                chainTestnetLabel(chain),
                fontSize = 8.sp,
                fontWeight = FontWeight.Black,
                color = Color.White,
                lineHeight = 9.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFFE5484D))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}

// ── helpers ────────────────────────────────────────────────────────────────

private enum class DateKind { BIRTH, EXPIRY }

/** MRZ YYMMDD -> ISO 8601 "YYYY-MM-DD" with century inference (birth: sliding
 *  window vs current year; expiry: always 2000s). "—" on malformed input. */
private fun isoDate(yymmdd: String, kind: DateKind): String {
    if (yymmdd.length != 6 || !yymmdd.all { it.isDigit() }) return "—"
    val yy = yymmdd.substring(0, 2).toInt()
    val century = when (kind) {
        DateKind.BIRTH -> {
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
            val currentYY = cal.get(Calendar.YEAR) % 100
            if (yy <= currentYY) 2000 else 1900
        }
        DateKind.EXPIRY -> 2000
    }
    return "${century + yy}-${yymmdd.substring(2, 4)}-${yymmdd.substring(4, 6)}"
}

/** Date of issue from DG12 tag 0x5F26 (ASCII "YYYYMMDD") -> "YYYY-MM-DD".
 *  null when DG12 is absent or doesn't carry it (the field then shows "—").
 *  We do NOT substitute the estimated issue date here. */
private fun issueDate(dg12: ByteArray?): String? {
    val b = dg12 ?: return null
    var i = 0
    while (i + 2 < b.size) {
        if (b[i] == 0x5F.toByte() && b[i + 1] == 0x26.toByte()) {
            // BER-TLV length: short form (0x08) OR long form one-byte (0x81 0x08).
            // Some issuers encode DG12 0x5F26 long-form, which the old short-form
            // -only scan missed (the date then never appeared).
            var p = i + 2
            var len = b[p].toInt() and 0xFF
            if (len == 0x81 && p + 1 < b.size) { p += 1; len = b[p].toInt() and 0xFF }
            val start = p + 1
            if (len == 8 && start + len <= b.size) {
                val s = String(b, start, len, Charsets.US_ASCII)
                if (s.length == 8 && s.all { it.isDigit() }) {
                    return "${s.substring(0, 4)}-${s.substring(4, 6)}-${s.substring(6, 8)}"
                }
            }
        }
        i++
    }
    return null
}

private fun cleanName(s: String): String {
    val cleaned = s.replace("<", " ").split(" ").filter { it.isNotEmpty() }.joinToString(" ")
    return cleaned.ifEmpty { "—" }
}

/** alpha-3 -> alpha-2 (ISO 3166) for the 2-letter codes; falls back to the
 *  uppercased input. */
private fun issuerCode(alpha3: String): String =
    com.elabify.app.maknoon.iddocument.ISO3166.alpha2(alpha3) ?: alpha3.uppercase()

/** alpha-3 -> flag emoji via alpha-2 regional indicators. Empty when unknown.
 *  Mirrors iOS PassportCardDetailView.flagEmoji(forAlpha3:). */
internal fun flagEmoji(alpha3: String): String {
    val a2 = com.elabify.app.maknoon.iddocument.ISO3166.alpha2(alpha3) ?: return ""
    if (a2.length != 2) return ""
    val base = 0x1F1E6
    val sb = StringBuilder()
    for (ch in a2.uppercase()) {
        if (ch !in 'A'..'Z') return ""
        sb.appendCodePoint(base + (ch.code - 'A'.code))
    }
    return sb.toString()
}

private fun monogram(doc: IDDocument): String {
    val given = (doc.latinGivenNames ?: doc.givenNames).trim()
    val family = (doc.latinSurname ?: doc.surname).trim()
    val a = given.firstOrNull()?.toString() ?: ""
    val f = family.firstOrNull()?.toString() ?: ""
    val m = (a + f).uppercase()
    return m.ifEmpty { "ID" }
}

/** Chains shown to end users. Testnets (Sepolia eip155:11155111, Base Sepolia
 *  eip155:84532, anvil, devnets) are anchored for testing but never rendered in
 *  the clients - they are admin-only in the issuer console (ADR-0040). Explicit
 *  production allowlist, not a testnet heuristic (CAIP-2 84532 has no "sepolia"
 *  substring). Mirrors iOS ChainMark.isProduction. */
private val PRODUCTION_CHAINS = setOf("eip155:1", "eip155:8453", "eip155:137")

fun isProductionChain(chain: String): Boolean = chain.lowercase() in PRODUCTION_CHAINS

/** Every chain we know, in the order a holder should see them: production
 *  first, then testnets, each group in a deliberate precedence rather than
 *  alphabetically.
 *
 *  The issuer anchors in whatever order the batches land, which is a race
 *  between nine chains and differs run to run. Rendering that order put the
 *  gold "primary" ring on whichever chain happened to confirm first, so the
 *  same credential looked different on two devices.
 *
 *  Mirrors iOS ChainMark.canonicalOrder; the two lists are one decision
 *  expressed twice and must carry the same entries in the same order. */
private val CANONICAL_CHAIN_ORDER = listOf(
    // Production.
    "eip155:1",          // Ethereum
    "eip155:8453",       // Base
    "eip155:137",        // Polygon
    "eip155:177",        // HashKey Chain
    "eip155:1672",       // Pharos
    "eip155:42161",      // Arbitrum
    // Testnets.
    "eip155:11155111",   // Sepolia
    "eip155:84532",      // Base Sepolia
    "eip155:133",        // HashKey Testnet
    "eip155:688689",     // Pharos Atlantic
)

/** Rank for sorting. Known chains sort by their position in
 *  [CANONICAL_CHAIN_ORDER]; anything else sorts after all of them, so a chain
 *  we have never heard of can never displace a chain we have. */
private fun chainDisplayRank(chain: String): Int =
    CANONICAL_CHAIN_ORDER.indexOf(chain.lowercase()).let { if (it < 0) Int.MAX_VALUE else it }

/** Anchors in canonical display order.
 *
 *  Total and dependent on nothing but the chain ids, so two devices holding
 *  the same credential always draw the same strip: rank first, then CAIP-2 id
 *  to break ties among the unranked. Mirrors iOS ChainMark.sortedForDisplay. */
fun sortedAnchorsForDisplay(anchors: List<AnchorEntry>): List<AnchorEntry> =
    anchors.sortedWith(
        compareBy({ chainDisplayRank(it.chain) }, { it.chain.lowercase() }),
    )

/** True for a non-production anchor (drives the red testnet pill).
 *
 *  Unknown chains count as non-production. The old substring heuristic returned
 *  false for anything without "sepolia"/"testnet"/"devnet" in its id, so a
 *  Pharos Atlantic anchor (eip155:688689) was treated as production-grade for
 *  styling while being hidden from the card entirely. Failing safe here is the
 *  direction that cannot overstate an anchor. Mirrors iOS ChainMark. */
private val KNOWN_MAINNETS = setOf(
    "eip155:1", "eip155:8453", "eip155:42161", "eip155:137", "eip155:1672", "eip155:177",
)

private fun chainIsTestnet(chain: String): Boolean {
    val c = chain.lowercase()
    if (c in KNOWN_MAINNETS) return false
    if (c.startsWith("bip122:") || c.startsWith("tron:")) return false
    return true
}

/** Block-explorer URL for the registry contract address on a chain; null when
 *  the chain has no contract-address explorer. Mirrors iOS ChainMark. */
private fun explorerUrl(chain: String, address: String): String? {
    val id = chain.lowercase()
    val base = when {
        id == "eip155:1" -> "https://etherscan.io/address/"
        id == "eip155:11155111" -> "https://sepolia.etherscan.io/address/"
        id == "eip155:8453" -> "https://basescan.org/address/"
        id == "eip155:84532" -> "https://sepolia.basescan.org/address/"
        id == "eip155:42161" -> "https://arbiscan.io/address/"
        id == "eip155:137" -> "https://polygonscan.com/address/"
        id.startsWith("solana:") -> "https://explorer.solana.com/address/"
        id.startsWith("tron:") || id.contains("tron") -> "https://tronscan.org/#/contract/"
        else -> null
    } ?: return null
    var s = base + address
    if (id.startsWith("solana:") && (id.contains("devnet") || id.contains("testnet"))) s += "?cluster=devnet"
    return s
}

/** Block-explorer URL for a batch anchor TRANSACTION on a chain; null when the
 *  chain has no transaction explorer we know of. This is the link that lets a
 *  holder check an anchor claim against the chain itself rather than taking
 *  the card's word for it. Mirrors iOS ChainMark.explorerTxURL. */
private fun explorerTxUrl(chain: String, txHash: String): String? {
    val id = chain.lowercase()
    val base = when {
        id == "eip155:1" -> "https://etherscan.io/tx/"
        id == "eip155:11155111" -> "https://sepolia.etherscan.io/tx/"
        id == "eip155:8453" -> "https://basescan.org/tx/"
        id == "eip155:84532" -> "https://sepolia.basescan.org/tx/"
        id == "eip155:42161" -> "https://arbiscan.io/tx/"
        id == "eip155:137" -> "https://polygonscan.com/tx/"
        id.startsWith("solana:") -> "https://explorer.solana.com/tx/"
        id.startsWith("tron:") || id.contains("tron") -> "https://tronscan.org/#/transaction/"
        else -> null
    } ?: return null
    var s = base + txHash
    if (id.startsWith("solana:") && (id.contains("devnet") || id.contains("testnet"))) s += "?cluster=devnet"
    return s
}

/** Brand-logo drawable for an anchor chain (name or CAIP-2). null -> glyph. */
private fun chainDrawable(chain: String): Int? {
    val c = chain.lowercase()
    return when {
        // Base mainnet (8453) + Base Sepolia (84532) carry the Base mark.
        c == "eip155:8453" || c == "eip155:84532" || c.contains("base") -> R.drawable.ic_chain_base
        // Ethereum's mark ONLY for Ethereum's own chains. `contains("eip155")`
        // matched every EVM chain, so a Pharos or HashKey anchor would have worn
        // the Ethereum logo. An unrecognised chain falls through to null and
        // renders its glyph instead, which is honest.
        c == "eip155:1" || c == "eip155:11155111" || c.contains("eth") -> R.drawable.ic_chain_ethereum
        c.contains("solana") || c.contains("sol") -> R.drawable.ic_chain_solana
        c.contains("bip122") || c.contains("bitcoin") || c.contains("btc") -> R.drawable.ic_chain_bitcoin
        c.contains("tron") || c.contains("trx") -> R.drawable.ic_chain_tron
        c.contains("light") -> R.drawable.ic_chain_lightning
        else -> null
    }
}

/** Short red caption for a testnet anchor chip (e.g. "Sepolia", "Devnet"). */
private fun chainTestnetLabel(chain: String): String {
    val c = chain.lowercase()
    return when {
        c.contains("sepolia") || c == "eip155:11155111" || c == "eip155:84532" -> "Sepolia"
        c.contains("devnet") -> "Devnet"
        c.contains("goerli") -> "Goerli"
        c == "eip155:688689" || c == "eip155:133" -> "Testnet"
        // A chain we have no mark for. "Unverified" rather than "TEST" because we
        // do not actually know it is a test chain; we know only that it is not on
        // the production allowlist. Matches iOS ChainMark.
        else -> "Unverified"
    }
}

/** Friendly name for an anchor chain. An unrecognised chain is named by its own
 *  CAIP-2 id, which is honest and is also exactly what a holder needs to look
 *  it up. Mirrors iOS ChainMark.forCAIP2(...).name. */
internal fun chainDisplayName(chain: String): String = when (chain.lowercase()) {
    "eip155:1" -> "Ethereum"
    "eip155:11155111" -> "Ethereum Sepolia"
    "eip155:8453" -> "Base"
    "eip155:84532" -> "Base Sepolia"
    "eip155:42161" -> "Arbitrum"
    "eip155:137" -> "Polygon"
    "eip155:1672" -> "Pharos"
    "eip155:688689" -> "Pharos Atlantic"
    "eip155:177" -> "HashKey Chain"
    "eip155:133" -> "HashKey"
    else -> {
        val c = chain.lowercase()
        when {
            c.startsWith("solana:") -> "Solana"
            c.startsWith("bip122:") || c.contains("bitcoin") -> "Bitcoin"
            c.startsWith("tron:") || c.contains("tron") -> "Tron"
            else -> chain
        }
    }
}

/**
 * Every network a credential is anchored on, in canonical order.
 *
 * The card's strip fits three chips and then says "+6", which names nothing.
 * This is where the holder finds out which six, and can follow each one to the
 * chain to check the claim rather than trusting the card.
 *
 * A LazyColumn, so the list is never truncated however many chains are added.
 * Mirrors iOS AnchorListSheet.
 */
@Composable
internal fun AnchorListSheet(
    anchors: List<AnchorEntry>,
    /** Anchors the testnet toggle removed, shown as a count so a filtered
     *  list never reads as "anchored on nothing". */
    hiddenCount: Int = 0,
    credentialId: String? = null,
    onReplaced: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                stringResource(R.string.anchors_sheet_title),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (anchors.isEmpty() && hiddenCount == 0) {
            // An empty list is still worth showing: this is the credential that
            // needs the screen most, and hiding it hid the only way in.
            item {
                Text(
                    stringResource(R.string.anchors_sheet_empty),
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(anchors) { a -> AnchorRow(a) }
        }
        if (hiddenCount > 0) {
            item {
                Text(
                    stringResource(R.string.anchors_hidden_testnets, hiddenCount.toString()),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (credentialId != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                result = null
                                scope.launch {
                                    val outcome = LedgerUpgrade.runForCredential(context, credentialId)
                                    busy = false
                                    val replaced = outcome is LedgerUpgrade.Outcome.Collect ||
                                        outcome is LedgerUpgrade.Outcome.Upgraded
                                    result = when (outcome) {
                                        is LedgerUpgrade.Outcome.Upgraded -> context.getString(
                                            R.string.anchors_new_networks_reissuing,
                                            outcome.newLedgers.joinToString(", ") { chainDisplayName(it) },
                                        )
                                        // The case that made this look broken:
                                        // the wallet held an older card while
                                        // the issuer already had a newer one.
                                        LedgerUpgrade.Outcome.Collect ->
                                            context.getString(R.string.anchors_new_networks_collect)
                                        // Both success paths hand back a NEW
                                        // cid that supersedes the one this
                                        // sheet was opened for, so the sheet
                                        // would otherwise keep showing the
                                        // anchors it captured on open and a
                                        // successful collect would look
                                        // identical to a hang.
                                        LedgerUpgrade.Outcome.AlreadyCurrent ->
                                            context.getString(R.string.anchors_new_networks_current)
                                        // No new credential: the card keeps
                                        // its identity and gains anchors.
                                        is LedgerUpgrade.Outcome.Anchoring -> context.getString(
                                            R.string.anchors_anchoring,
                                            outcome.chains.joinToString(", ") { chainDisplayName(it) },
                                        )
                                        is LedgerUpgrade.Outcome.Declined -> outcome.why
                                        // Never report a failure as "nothing to
                                        // do": only one of them is worth a retry.
                                        is LedgerUpgrade.Outcome.Failed -> context.getString(
                                            R.string.anchors_new_networks_failed,
                                            outcome.reason,
                                        )
                                    }
                                    if (replaced) {
                                        // The pickup poller runs on a
                                        // 10-second cadence; give it a few
                                        // turns before giving up and leaving
                                        // the message on screen.
                                        repeat(12) {
                                            kotlinx.coroutines.delay(5_000)
                                            if (!LedgerUpgrade.holdsCredential(context, credentialId)) {
                                                onReplaced()
                                                return@launch
                                            }
                                        }
                                    }
                                }
                            },
                        ) { Text(stringResource(R.string.anchors_new_networks_action)) }
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                    result?.let {
                        Text(
                            it,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(28.dp))
                }
            }
        }
    }
}

@Composable
private fun AnchorRow(anchor: AnchorEntry) {
    val uriHandler = LocalUriHandler.current
    val linkColor = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChainChip(anchor.chain, pinned = false, fg = MaterialTheme.colorScheme.onSurface)
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    chainDisplayName(anchor.chain),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                // The raw CAIP-2 id, because the friendly name for an
                // unrecognised chain IS the id and a holder checking an anchor
                // needs the exact one either way.
                Text(
                    anchor.chain,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            stringResource(R.string.anchors_anchored_at, formatAnchorTime(anchor.anchoredAt)),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            explorerTxUrl(anchor.chain, anchor.batchTxHash)?.let { url ->
                AnchorLink(stringResource(R.string.anchors_transaction), linkColor) {
                    uriHandler.openUri(url)
                }
            }
            explorerUrl(anchor.chain, anchor.registry)?.let { url ->
                AnchorLink(stringResource(R.string.anchors_registry), linkColor) {
                    uriHandler.openUri(url)
                }
            }
        }
    }
}

@Composable
private fun AnchorLink(label: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier.clickable(onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.OpenInNew, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = color,
            textDecoration = TextDecoration.Underline,
        )
    }
}

/** Anchor timestamp (unix seconds) in the device's locale and time zone. */
private fun formatAnchorTime(epochSeconds: Long): String =
    java.text.DateFormat
        .getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        .format(java.util.Date(epochSeconds * 1000L))
