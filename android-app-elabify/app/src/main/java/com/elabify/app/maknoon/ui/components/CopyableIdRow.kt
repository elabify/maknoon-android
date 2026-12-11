package com.elabify.app.maknoon.ui.components

// A long opaque identifier the holder needs to read back, check against
// something, or hand to an issuer: shown elided, copied in full.
//
// Mirrors iOS CopyableID.swift so the wallet id, the credential id and the
// holder DID behave identically on both platforms.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.elabify.app.maknoon.R
import kotlinx.coroutines.delay

/** Middle-elided bare hex id: `0x157bf4…8ea8`. */
fun truncatedId(s: String, lead: Int = 8, trail: Int = 4): String =
    if (s.length <= lead + trail + 1) s else s.take(lead) + "…" + s.takeLast(trail)

/**
 * Middle-elided DID that keeps the readable method and role segments and elides
 * only the address: `did:elabify:key:holder:0xa269…9ddf`.
 */
fun truncatedDid(s: String): String {
    val i = s.indexOf(":0x")
    if (i < 0) return truncatedId(s, lead = 16, trail = 6)
    val head = s.substring(0, i)
    val hex = s.substring(i + 1)
    if (hex.length <= 12) return s
    return "$head:${hex.take(6)}…${hex.takeLast(4)}"
}

@Composable
fun CopyableIdRow(
    title: String,
    /** Copied in full, never truncated. */
    value: String,
    modifier: Modifier = Modifier,
    display: String = truncatedId(value),
    tint: Color? = null,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { delay(1_500); copied = false }
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.labelSmall,
                color = tint?.copy(alpha = 0.7f) ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                display,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = tint ?: MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = {
            clipboard.setText(AnnotatedString(value))
            copied = true
        }) {
            Icon(
                if (copied) Icons.Filled.Check else Icons.Outlined.ContentCopy,
                contentDescription = stringResource(if (copied) R.string.copied else R.string.copy_labelled, title),
                tint = tint ?: MaterialTheme.colorScheme.primary,
            )
        }
    }
}
