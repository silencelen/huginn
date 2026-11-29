package com.silencelen.huginn.ui.setup

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.silencelen.huginn.data.PairLink
import com.silencelen.huginn.data.PairStage
import com.silencelen.huginn.data.PairWords
import com.silencelen.huginn.ui.HuginnViewModel
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import com.silencelen.huginn.ui.theme.StateKind
import com.silencelen.huginn.ui.theme.stateColor

/**
 * The Android half of QR pairing that is pure, so a plain JVM test can hold it.
 */
object PairGlue {

    /**
     * What the Scan button says when the scanner did not give a code, or null for a scan
     * the person cancelled. [playServicesOk]: Google Play services is on this phone and
     * current; [code]: the [MlKitException] error code, when that is what failed.
     */
    fun scanFailure(playServicesOk: Boolean, code: Int?): String? = when {
        !playServicesOk -> PairWords.SCAN_NO_PLAY_SERVICES
        code == MlKitException.CODE_SCANNER_CANCELLED -> null
        code == MlKitException.CODE_SCANNER_GOOGLE_PLAY_SERVICES_VERSION_TOO_OLD -> PairWords.SCAN_NO_PLAY_SERVICES
        code == MlKitException.UNAVAILABLE || code == MlKitException.CODE_SCANNER_UNAVAILABLE -> PairWords.SCAN_DOWNLOADING
        else -> PairWords.SCAN_FAILED
    }

    /**
     * The pairing link a VIEW intent carries, or null. Only `huginn://pair`; it goes to the
     * confirm card and is never redeemed from here.
     */
    fun deepLinkText(action: String?, data: String?): String? =
        data?.takeIf { action == Intent.ACTION_VIEW && PairLink.looksLikeOne(it) }

    /** What a paste found: the link, or why there is nothing to offer. */
    fun pasteRefusal(clip: String?): String? =
        if (!PairLink.looksLikeOne(clip)) PairWords.PASTE_EMPTY else null
}

private fun playServicesOk(context: Context): Boolean = runCatching {
    GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
}.getOrDefault(false)

/**
 * "Scan QR code" and "Paste pairing link", beside the manual route list and token field —
 * which stay. Either one opens the confirm card ([PairConfirmDialog]); neither connects.
 *
 * The scan runs in Google Play services' own screen (no camera permission here). Without
 * Play services, or while its scanner module is still being installed, the Scan button says
 * so and Paste still works.
 */
@Composable
fun PairEntry(vm: HuginnViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var note by remember { mutableStateOf<String?>(null) }

    fun paste(text: String?) {
        note = PairGlue.pasteRefusal(text) ?: vm.offerPairText(text.orEmpty())
    }

    fun scan() {
        note = null
        if (!playServicesOk(context)) { note = PairGlue.scanFailure(false, null); return }
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        runCatching {
            GmsBarcodeScanning.getClient(context, options).startScan()
                .addOnSuccessListener { note = vm.offerPairText(it.rawValue.orEmpty()) }
                .addOnFailureListener { e -> note = PairGlue.scanFailure(true, (e as? MlKitException)?.errorCode) }
        }.onFailure { note = PairGlue.scanFailure(true, null) }
    }

    Column(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = ::scan, modifier = Modifier.fillMaxWidth().testTag("pair.scan")) {
            Text(PairWords.SCAN)
        }
        OutlinedButton(
            onClick = { paste(clipboard.getText()?.text) },
            modifier = Modifier.fillMaxWidth().testTag("pair.paste"),
        ) {
            Text(PairWords.PASTE)
        }
        note?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The confirm card for a pairing link, wherever it came from: the host(s), the server
 * certificate's short fingerprint, Connect / Cancel — and first, over a phone that already
 * has a server, "Replace your current server?". Draws nothing without an offer.
 */
@Composable
fun PairConfirmDialog(vm: HuginnViewModel) {
    val offer by vm.pairOffer.collectAsStateWithLifecycle()
    val o = offer ?: return
    val mono = LocalMonoStyle.current.fontFamily
    when (o.stage) {
        PairStage.REPLACE -> AlertDialog(
            onDismissRequest = vm::cancelPair,
            title = { Text(PairWords.REPLACE_TITLE) },
            text = { Text(PairWords.REPLACE_BODY) },
            confirmButton = { TextButton(onClick = vm::replacePair) { Text(PairWords.REPLACE) } },
            dismissButton = { TextButton(onClick = vm::cancelPair) { Text(PairWords.CANCEL) } },
        )
        PairStage.PAIRED -> AlertDialog(
            onDismissRequest = vm::cancelPair,
            text = { Text(o.message ?: PairWords.PAIRED) },
            confirmButton = { TextButton(onClick = vm::cancelPair) { Text("OK") } },
        )
        PairStage.CONFIRM, PairStage.WORKING, PairStage.FAILED -> {
            val working = o.stage == PairStage.WORKING
            AlertDialog(
                onDismissRequest = { if (!working) vm.cancelPair() },
                title = { Text(PairWords.confirmTitle(o.link)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (h in o.link.hosts) Text(h, fontFamily = mono, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Server certificate ${o.link.fpShort}",
                            fontFamily = mono,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        o.message?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = stateColor(StateKind.ERROR))
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = vm::connectPair, enabled = !working) {
                        Text(if (working) PairWords.CONNECTING else PairWords.CONNECT)
                    }
                },
                dismissButton = {
                    TextButton(onClick = vm::cancelPair, enabled = !working) { Text(PairWords.CANCEL) }
                },
            )
        }
    }
}
