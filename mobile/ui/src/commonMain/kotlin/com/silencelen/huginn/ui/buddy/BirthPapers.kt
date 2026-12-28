package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.Key
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The birth certificates of the buddy's family in one app: which of them is open. An app has one of these, shows what is open with
 * [BirthCertificates] over all it has, and gives it to whatever is to open one by [LocalBirthPapers].
 *
 * It is kept beside the screen, so that a phone that is turned has the certificate open still.
 *
 * @param scope the app's own
 */
@Stable
class BirthPapers(val keeper: BuddyKeeper, private val scope: CoroutineScope) {
    /** Whose certificate is open, by its generation, and in which family. [over] a text field that goes on having the keyboard. */
    internal data class Open(val family: String?, val generation: Int, val byItself: Boolean, val over: Boolean = false)

    internal var on by mutableStateOf<Open?>(null)
        private set

    /** Whose certificate is open. Null: none is. */
    val open: Int? get() = on?.generation

    /** Opens that of the one of this [generation]: somebody asked for it. */
    fun show(generation: Int) = opens(Open(keeper.state.value.view?.family, generation, byItself = false))

    internal fun comes(generation: Int, over: Boolean) = opens(Open(keeper.state.value.view?.family, generation, byItself = true, over))

    private fun opens(it: Open) {
        goes = false
        on = it
        // Whoever has it before them needs no introduction any more.
        if (keeper.state.value.born == it.generation) scope.launch { keeper.introduced() }
    }

    fun close() { if (held) goes = true else on = null }

    private var held = false
    private var goes = false

    /** Does [what] with the open one while that is there: closed meanwhile, it goes right after it. */
    internal suspend fun <T> holding(what: suspend () -> T): T {
        held = true
        try { return what() } finally {
            held = false
            if (goes) close()
            goes = false
        }
    }

    private val keys = MutableStateFlow(0L)

    /** Somebody is at the keyboard: none comes by itself before they have left it alone for a while. */
    internal var typing by mutableStateOf(false)
        private set

    internal suspend fun followKeys() {
        keys.collectLatest { n ->
            if (n == 0L) return@collectLatest
            typing = true
            delay(QUIET_MS)
            typing = false
        }
    }

    /** Puts away the one that lies over a text field, if that is what is wanted ([meant]). Null: there is none. */
    internal var escape: (() -> Boolean)? = null

    /**
     * A window with a keyboard says so of each [key] that is pressed in it, before anything there gets that. Whether it was for the
     * certificate: Escape is, for one that lies over a text field, and everything else goes on into that.
     */
    fun typed(key: Key): Boolean {
        keys.update { it + 1 }
        return key == Key.Escape && escape?.invoke() == true
    }

    /**
     * What a press on "Birth certificate" does, for the one of this [generation], or for the buddy there is now. Null: there is
     * none to be had, and nothing is to hint at one. That is on a server that writes none, and while an egg opens: who comes out of
     * it is seen there first.
     */
    fun press(state: BuddyState, generation: Int? = null): (() -> Unit)? {
        val living = state.view?.buddy?.generation
        val of = generation ?: living ?: return null
        return if (state.certifies != true || of == living && state.opening != null) null else ({ show(of) })
    }
}

/** What opens a birth certificate where this is. Null: nothing does. */
val LocalBirthPapers = staticCompositionLocalOf<BirthPapers?> { null }

/** [BirthPapers.press] where this is. */
@Composable
fun birthPress(generation: Int? = null): (() -> Unit)? {
    val papers = LocalBirthPapers.current ?: return null
    val state by papers.keeper.state.collectAsState()
    return papers.press(state, generation)
}

/** After the egg has opened there is a moment for whoever came out of it. */
private const val BREATH_MS = 1_400L
/** Nobody is at the keyboard any more once they have pressed no key for so long. */
private const val QUIET_MS = 5_000L

/**
 * The certificate that is open, over whatever is on the screen, and that of whoever has hatched here ([BuddyState.born]): it comes by
 * itself, once, as soon as that is no trouble to anybody.
 *
 * @param comes whether it may come now: somebody looks at the place where the buddy is, and has nothing open before
 *   them. While the buddy itself asks something it does not come either.
 * @param playing as in [BuddySprite]
 * @param still nothing is to move
 * @param seen somebody can see this app at all
 * @param writing whether a text field has the keyboard now: whatever comes by itself leaves it that, and lies in this place and not in a
 *   window of its own
 */
@Composable
fun BirthCertificates(papers: BirthPapers, comes: Boolean, playing: StateFlow<Boolean>, still: Boolean, seen: Boolean = true, writing: () -> Boolean = { false }) {
    val keeper = papers.keeper
    val state by keeper.state.collectAsState()
    val family = state.view?.family
    // Whether there are any is known before somebody looks for them, and what is on the newest is here when it is asked for.
    LaunchedEffect(keeper, family, state.view?.buddy?.generation, state.certifies == null, seen) { if (seen) keeper.certify() }
    LaunchedEffect(papers) { papers.followKeys() }
    val born = state.born?.takeIf { comes && papers.on == null && state.asks == null && !papers.typing && state.certifies != false }
    LaunchedEffect(born) {
        if (born == null) return@LaunchedEffect
        delay(BREATH_MS)
        if (keeper.insisting { keeper.birth(born) } != null) papers.comes(born, over = writing())
    }
    // What is saved from one goes on once that is closed.
    val scope = rememberCoroutineScope()
    val making = remember { Making(scope) }
    val on = papers.on ?: return
    LaunchedEffect(on, family) { if (on.family != family) papers.close() }
    if (on.family != family) return
    key(on) { BirthOpen(on, papers, making, playing, still) }
}

/**
 * Whether somebody in the garden is free for the certificate of the one [born] there: nothing is open, nothing goes on that is to be
 * seen once, and the old one has taken its child to the tree and climbed up. Where nothing moves nobody waits for that.
 */
fun GardenVisit.isFree(garden: GardenState, born: Int?, still: Boolean): Boolean {
    val here = garden.garden
    return card == null && quietly && !watches && (still || here != null && here.handover == null && here.family.any { it.generation == born })
}
