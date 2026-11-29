package com.silencelen.huginn.ui.setup

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.silencelen.huginn.data.HuginnSettings
import com.silencelen.huginn.notify.Heartbeat
import com.silencelen.huginn.notify.SessionWatchWorker
import com.silencelen.huginn.settings.PermissionAnswer
import com.silencelen.huginn.settings.PhoneSetupFacts
import com.silencelen.huginn.settings.PhoneSetupFlow
import com.silencelen.huginn.settings.PhoneSetupState
import com.silencelen.huginn.settings.PhoneSetupStep
import com.silencelen.huginn.settings.PhoneStepStatus
import com.silencelen.huginn.ui.HuginnViewModel
import com.silencelen.huginn.ui.imeAndSystemNavPadding
import com.silencelen.huginn.ui.settings.HOST_PAIR_SUMMARY
import com.silencelen.huginn.ui.settings.HOST_ROUTE_SUMMARY
import com.silencelen.huginn.ui.settings.HostTokenField
import com.silencelen.huginn.ui.settings.PhoneSetupRules
import com.silencelen.huginn.ui.settings.PhoneSetupScaffold
import com.silencelen.huginn.ui.settings.SettingsRouteListRow
import com.silencelen.huginn.ui.settings.rememberRouteListActions
import kotlinx.coroutines.launch

/**
 * The Android half of the first run that is still pure, so a plain JVM test can hold it.
 */
object PhoneSetupGlue {

    /**
     * What a runtime-permission result means for the flow.
     *
     * Android says nothing directly about "don't ask again"; what it says is
     * whether a RATIONALE should be shown, which after a denial is true exactly
     * while the system would still show its dialog. False after a denial is the
     * second "no", and the system will not ask a third time.
     */
    fun answerOf(granted: Boolean, rationale: Boolean): PermissionAnswer = when {
        granted -> PermissionAnswer.GRANTED
        rationale -> PermissionAnswer.DENIED
        else -> PermissionAnswer.DENIED_FOR_GOOD
    }

    /** A token saved and a route pinned. The first run's "is there a server" — not proof that it answers. */
    fun serverConfigured(token: String, activeUrl: String): Boolean = token.isNotBlank() && activeUrl.isNotBlank()

    /** The runtime permission a step asks, or null where it is not one (battery is a system dialog). */
    fun permissionOf(step: PhoneSetupStep): String? = when (step) {
        PhoneSetupStep.NOTIFY -> "android.permission.POST_NOTIFICATIONS"
        PhoneSetupStep.MIC -> "android.permission.RECORD_AUDIO"
        else -> null
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

private fun granted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** What is true on this phone right now. Re-read on every resume. */
private fun readFacts(context: Context, vm: HuginnViewModel, claude: PhoneStepStatus? = null) = PhoneSetupFacts(
    sdkInt = Build.VERSION.SDK_INT,
    serverConfigured = PhoneSetupGlue.serverConfigured(vm.token.value, vm.routeBook.value.activeUrl),
    // The same answer the app's own notification row reads (permission AND the app switch).
    notifyGranted = SessionWatchWorker.canNotify(context),
    batteryExempt = Heartbeat.isExemptFromDoze(context),
    micGranted = granted(context, Manifest.permission.RECORD_AUDIO),
    claude = claude,
)

/**
 * The phone's first run, over the whole app.
 *
 * @param rerun opened from Settings ("Run setup again"): from the top, every step
 *   re-read. Otherwise the launch: resumes where it was left.
 * @param onPermissionsChanged the app keeps its own copies of "notifications
 *   allowed" and "mic ready"; this tells it to re-read them.
 */
@Composable
fun PhoneSetupDialog(
    vm: HuginnViewModel,
    rerun: Boolean,
    nowMs: Long,
    onPermissionsChanged: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember {
        val stored = PhoneSetupFlow.decode(vm.phoneSetupRaw.value)
        val facts = readFacts(context, vm)
        mutableStateOf(if (rerun) PhoneSetupFlow.rerun(stored, facts) else PhoneSetupFlow.start(stored, facts))
    }
    var busy by remember { mutableStateOf(false) }
    var tokenDraft by rememberSaveable { mutableStateOf(vm.token.value) }

    // ⚠ EVERY CHANGE IS WRITTEN. Android takes the process away while the reader
    // is in system settings granting a permission — the moment this flow most
    // needs to come back where it was.
    LaunchedEffect(state) { vm.savePhoneSetup(PhoneSetupFlow.encode(state)) }

    fun relive() {
        state = PhoneSetupFlow.withLive(state, readFacts(context, vm))
        onPermissionsChanged()
    }

    // Re-read on resume: back from system settings, a switch may have moved.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) relive() }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun answered(step: PhoneSetupStep, permission: String, ok: Boolean) {
        val rationale = context.activity()?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, permission) } ?: false
        state = PhoneSetupFlow.answer(state, step, PhoneSetupGlue.answerOf(ok, rationale))
        onPermissionsChanged()
    }
    val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // canNotify, not the raw grant: the app-level switch can still be off.
        answered(PhoneSetupStep.NOTIFY, Manifest.permission.POST_NOTIFICATIONS, ok && SessionWatchWorker.canNotify(context))
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        answered(PhoneSetupStep.MIC, Manifest.permission.RECORD_AUDIO, ok)
    }
    // The system's own dialog; its result code means nothing, the exemption is re-read.
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val exempt = Heartbeat.isExemptFromDoze(context)
        state = PhoneSetupFlow.answer(state, PhoneSetupStep.BATTERY, if (exempt) PermissionAnswer.GRANTED else PermissionAnswer.DENIED)
    }

    fun openSettingsPage(step: PhoneSetupStep) {
        val pkg = context.packageName
        val intent = when (step) {
            PhoneSetupStep.NOTIFY -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            PhoneSetupStep.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$pkg"))
        }
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun ask(step: PhoneSetupStep) {
        when (step) {
            PhoneSetupStep.NOTIFY -> notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            PhoneSetupStep.MIC -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            PhoneSetupStep.BATTERY -> {
                // The manifest declares REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, so the
                // direct dialog is allowed; a phone with no such screen gets the list.
                val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:${context.packageName}"))
                if (runCatching { batteryLauncher.launch(direct) }.isFailure) openSettingsPage(step)
            }
            else -> Unit
        }
    }

    fun checkClaude() {
        busy = true
        scope.launch {
            val verdict = vm.setupClaude()
            state = PhoneSetupFlow.claudeChecked(state, verdict)
            busy = false
        }
    }

    // CLAUDE checks itself on arrival: it is the daemon's report, nothing to decide.
    LaunchedEffect(state.current, state.finished) {
        if (!state.finished && state.current == PhoneSetupStep.CLAUDE &&
            state.statusOf(PhoneSetupStep.CLAUDE) == PhoneStepStatus.Pending && !busy
        ) checkClaude()
    }

    fun primary() {
        if (state.finished) { onDone(); return }
        val step = state.current
        val st = state.statusOf(step)
        when {
            step == PhoneSetupStep.CONNECT && st !is PhoneStepStatus.Done -> {
                busy = true
                scope.launch {
                    state = vm.setupConnect(tokenDraft).fold(
                        onSuccess = { PhoneSetupFlow.connected(state, it) },
                        onFailure = { PhoneSetupFlow.connectFailed(state, it.message ?: "huginn did not answer") },
                    )
                    busy = false
                }
            }
            step == PhoneSetupStep.CLAUDE && st == PhoneStepStatus.Pending -> checkClaude()
            PhoneSetupFlow.primaryAsks(state) -> ask(step)
            else -> state = PhoneSetupFlow.next(state)
        }
    }

    // A pairing link redeemed and proved from this step's confirm card: CONNECT
    // checks it the way its own button does — an authenticated call with the token
    // the pairing stored — so the step says "connected to …" from the daemon itself.
    val pairOffer by vm.pairOffer.collectAsStateWithLifecycle()
    LaunchedEffect(pairOffer?.stage) {
        if (pairOffer?.stage != com.silencelen.huginn.data.PairStage.PAIRED || state.finished) return@LaunchedEffect
        if (state.current != PhoneSetupStep.CONNECT) return@LaunchedEffect
        tokenDraft = vm.token.value
        busy = true
        state = vm.setupConnect(tokenDraft).fold(
            onSuccess = { PhoneSetupFlow.connected(state, it) },
            onFailure = { PhoneSetupFlow.connectFailed(state, it.message ?: "huginn did not answer") },
        )
        busy = false
    }

    fun close() {
        state = PhoneSetupFlow.close(state)
        vm.savePhoneSetup(PhoneSetupFlow.encode(state))
        onDone()
    }

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        // A dialog is a separate layout root: text in it must not register with the
        // app's selection container (OverlaysDisableSelectionTest).
        DisableSelection {
            // The system Back walks the flow back; on the first step it does nothing
            // rather than drop the reader into an app with no server.
            BackHandler(enabled = PhoneSetupFlow.canGoBack(state) && !busy) { state = PhoneSetupFlow.back(state) }
            // The pairing confirm card, drawn HERE while the first run is up (the app
            // root draws it otherwise), so it sits above this dialog, not under it.
            PairConfirmDialog(vm)
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                PhoneSetupScaffold(
                    state = state,
                    onPrimary = ::primary,
                    onSkip = { state = PhoneSetupFlow.skip(state) },
                    onBack = { state = PhoneSetupFlow.back(state) },
                    onClose = ::close,
                    onOpenStep = { state = PhoneSetupFlow.open(state, it) },
                    onAsk = ::ask,
                    onSystemSettings = ::openSettingsPage,
                    modifier = Modifier.imeAndSystemNavPadding(),
                    busy = busy,
                ) { step ->
                    when (step) {
                        PhoneSetupStep.CONNECT -> ConnectBody(vm, nowMs, tokenDraft) { tokenDraft = it }
                        PhoneSetupStep.CLAUDE -> if (state.statusOf(step) != PhoneStepStatus.Pending) {
                            TextButton(onClick = ::checkClaude, enabled = !busy) { Text(PhoneSetupRules.CHECK_AGAIN) }
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

/**
 * CONNECT: a QR code or a pasted pairing link (the quick way), then the SAME route list and
 * token field as Settings > Host & sign-in (the manual way, which stays).
 */
@Composable
private fun ConnectBody(vm: HuginnViewModel, nowMs: Long, token: String, onToken: (String) -> Unit) {
    val routeBook by vm.routeBook.collectAsStateWithLifecycle()
    val routeHealth by vm.routeHealth.collectAsStateWithLifecycle()
    val routeNote by vm.routeNote.collectAsStateWithLifecycle()
    val routeCandidate by vm.routeCandidate.collectAsStateWithLifecycle()
    val resolvingRoute by vm.resolvingRoute.collectAsStateWithLifecycle()
    Text(
        HOST_PAIR_SUMMARY,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    PairEntry(vm)
    SettingsRouteListRow(
        book = routeBook,
        actions = rememberRouteListActions(vm),
        health = routeHealth,
        nowMs = nowMs,
        summary = HOST_ROUTE_SUMMARY,
        finding = resolvingRoute,
        note = routeNote,
        // A placeholder, never a pre-filled value (D24).
        suggestedUrl = HuginnSettings.ROUTE_URL_PLACEHOLDER,
        candidate = routeCandidate,
    )
    HostTokenField(id = "host.token", value = token, onValueChange = onToken)
}
