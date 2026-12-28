package com.silencelen.huginn.desktop.notify

/** One bounded choice a toast may offer, when the platform can render buttons. */
data class AnswerOption(val number: Int, val label: String)

/**
 * The most answer buttons a toast draws, matching the phone's lock-screen split.
 * A toast's nonce covers exactly these and no option past them.
 */
const val MAX_ANSWER_BUTTONS: Int = 3

/** So many letters a button of a toast has room for, and what stands on it for an answer. */
const val ANSWER_ROOM: Int = 40
fun AnswerOption.onButton(): String = "$number. $label"

/**
 * A button that is not an answer to a pane question.
 *
 * [AnswerOption] carries a NUMBER because it selects a row of a dialog Claude
 * Code is showing, and it is refused without a fingerprint for the same reason.
 * "Undo that downgrade" is not that shape: there is no pane, no rows, and no
 * question — so it travels as a finished `huginn://` URL that this app built
 * itself, which is the only thing a toast backend can activate anyway. Every
 * one (Undo, and OK, which takes the toast down) carries its toast's nonce from
 * [ActivationNonces], like the answer buttons do.
 *
 * Still BOUNDED: a fixed label and a URL from [Activations], never free text. A
 * backend draws only `huginn://` links this app can parse; anything else is
 * dropped rather than handed to the shell.
 */
data class ToastAction(val label: String, val url: String)

/**
 * A notification, as the router describes it — before any platform has had an
 * opinion about what it can actually show.
 */
data class NotifyRequest(
    /** Post/withdraw identity. See [NavTarget.key]. */
    val key: String,
    val title: String,
    val body: String,
    /**
     * "Needs you" versus "news". The two natures stay separate everywhere, because
     * a blocking question and a finished run are not the same interruption: urgent
     * makes a sound and (where the platform allows) stays on screen until it is
     * dealt with; news is silent and may expire on its own.
     */
    val urgent: Boolean,
    val target: NavTarget,
    /**
     * Bounded single choices, at most a handful, and ONLY on a backend that says
     * [Notifier.supportsActions]. Never free text: the owner's rule for answering
     * from a lock screen or a toast is predetermined choices only.
     */
    val options: List<AnswerOption> = emptyList(),
    /**
     * The host's identity for the question the buttons answer. Null means the
     * buttons must not be rendered at all — an answer without a fingerprint is one
     * the host will type into whatever is on the pane. See [Activations.parse].
     */
    val fingerprint: String? = null,
    /**
     * What [body] is a question about, as its session shows it: the command, the folder. Said with it wherever there is room for that
     * ([com.silencelen.huginn.ui.PromptWords]).
     */
    val about: String = "",
    /** There is more to the question than [about] and [body] say. */
    val partly: Boolean = false,
    /** What it is about has not been read: too many asked at once. */
    val unread: Boolean = false,
    /** It is over by itself before long. */
    val ends: Boolean = false,
    /** It has been heard before: it stays where it is [urgent], and makes no sound. */
    val quiet: Boolean = false,
    /**
     * This toast's nonce from [ActivationNonces], stamped on every link it
     * carries: its answer buttons, and the `open` its body fires, which may then
     * take it down. Null means no answer buttons either: the fingerprint says
     * WHICH question, and only the nonce says this app offered the answer. See
     * [Activations.resolve].
     */
    val nonce: String? = null,
    /**
     * Buttons that activate a URL rather than answering a question. Rendered only
     * where [Notifier.supportsActions] is true, like [options].
     */
    val actions: List<ToastAction> = emptyList(),
)

/**
 * Where a notification actually goes.
 *
 * Split out because the honest answer differs per platform and per install, and
 * the router must not care: it decides WHAT to say and WHEN to take it back, and
 * a backend does as much of that as its OS allows. What each one really manages
 * is documented on the implementation, not promised here.
 */
interface Notifier {

    /** For the log and the diagnostics blob: which path notifications took. */
    val name: String

    /** True only where bounded answer buttons genuinely render. Never aspirational. */
    val supportsActions: Boolean get() = false

    /** True where [withdraw] genuinely takes a notification down. */
    val supportsWithdraw: Boolean get() = false

    /**
     * False once a backend has proven it cannot deliver. A notification path that
     * fails silently is the worst failure this layer has — the app looks quiet
     * rather than broken — so a backend that can detect its own failure says so
     * here and [FallbackNotifier] moves the next one to a path that works.
     */
    val healthy: Boolean get() = true

    /** What a [post] goes through now. It is another one once the first has proven that it cannot. */
    val through: Notifier get() = this

    /** Whether it needs this app's own tray icon, and shows nothing while there is none. */
    val byTray: Boolean get() = false

    fun post(request: NotifyRequest)

    /** Takes down whatever was posted under [key]. A no-op for an unknown key. */
    fun withdraw(key: String)

    fun close() {}
}

/** Used when there is nowhere to put a notification at all. Says so once. */
object NoNotifier : Notifier {
    override val name: String = "none"
    override fun post(request: NotifyRequest) = Unit
    override fun withdraw(key: String) = Unit
}

/**
 * Whether this notifier can ACTUALLY put a notification on screen — the honest
 * input to the `X-Huginn-Notify` claim. A [NoNotifier] (no tray, no libnotify)
 * and a backend that has proven itself unhealthy both return false, so the daemon
 * is not told this desktop is a route while nothing reaches the screen (which
 * would hold back the household Telegram fallback).
 */
fun Notifier.canDeliver(): Boolean = this !== NoNotifier && healthy
