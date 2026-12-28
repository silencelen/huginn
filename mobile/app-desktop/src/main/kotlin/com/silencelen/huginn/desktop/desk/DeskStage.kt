package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.DeskOut
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.awt.GraphicsEnvironment
import java.awt.Window

/** Shows the buddy on one screen of this computer, and round it what it tells, or what can be done with it. For the UI thread. */
internal class DeskStage(private val buddy: DeskBuddy, private val screen: DeskScreen) {
    /** In no list of windows, and nothing a window manager has a say in. */
    private val type = if (DeskBuddy.WINDOWS) Window.Type.UTILITY else Window.Type.POPUP

    suspend fun play(): Unit = coroutineScope {
        // Unplugged this very moment: with the next look it is at home.
        val where = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.firstOrNull { it.iDstring == screen.name }?.defaultConfiguration ?: return@coroutineScope
        val glass = Glass.all(DeskBuddy.WINDOWS).firstOrNull { it.name == screen.name } ?: return@coroutineScope
        val cut = DeskFigure.cut(where, DeskBuddy.WINDOWS) ?: throw UnsupportedOperationException("no window of another shape here")
        val name = buddy.state.value.view?.let { BuddyWords.picture(it) }.orEmpty()
        val figure = DeskFigure(glass, where, name, cut, buddy.still.first(), type, onPress = buddy::press, onMenu = buddy::openMenu)
        try {
            launch {
                buddy.menu.collectLatest { at ->
                    if (at == null) return@collectLatest
                    val clear = DeskMenu.clearOn(where, DeskBuddy.WINDOWS, buddy.seesThrough())
                    val menu = DeskMenu(buddy.rows, at, glass, where, clear, type, buddy.pictures, buddy.still.first()) { press -> buddy.closeMenu(); press() }
                    // It stands on their ground, and not under it.
                    if (clear == null) figure.raise()
                    val floats = launch { menu.floats() }
                    try { menu.left(::pointer) } finally { floats.cancel(); menu.close() }
                    buddy.closeMenu()
                }
            }
            launch {
                // Its paper is one and the same, whatever is on it.
                buddy.tells.map { t -> t?.let { Triple(it.call.takeIf { _ -> t.paper.isEmpty() }, it.at, it) } }.distinctUntilChanged { a, b -> a?.first == b?.first && a?.second == b?.second }.collect { told ->
                    val (one, at, first) = told ?: return@collect
                    val call = one ?: first.call
                    val clear = DeskMenu.clearOn(where, DeskBuddy.WINDOWS, buddy.seesThrough())
                    val tell = DeskTell(call, buddy.tells, at, { whole -> if (one != null) buddy.answers(call, whole) else buddy.answers((buddy.tells.value ?: first).paper) }, glass, where, clear, type, buddy.pictures, buddy.still.first(), onOpen = { buddy.onAnswer(call, null) }, onFirst = buddy.calls::first, onPick = if (one == null) buddy.walk::choose else null, onDrawn = { buddy.walk.drawn = it })
                    if (clear == null) figure.raise()
                    try { tell.shows { buddy.walk.reads = it } } finally { buddy.walk.reads = false; tell.close() }
                }
            }
            // A window manager may have put the window that is in use now over it.
            if (cut) launch { buddy.front.drop(1).collect { figure.raise() } }
            val shown = MutableStateFlow<Pair<DeskPictures, BuddyStep>?>(null)
            fun draw() {
                val out = buddy.walk.out.value ?: return
                val (pictures, step) = shown.value ?: return
                figure.draw(out.at, out.low, pictures, step, out.mirrored)
            }
            launch { DeskPlayer(buddy.walk.out, buddy.state, buddy.still, glass.scale, buddy::acted).follow(shown) }
            launch { shown.collect { draw() } }
            buddy.walk.out.collect { draw() }
        } finally {
            figure.close()
        }
    }
}

/**
 * Which of its pictures is shown when: the clip it plays out there, over and over, or first its answer to a touch, once.
 * It wakes only when a step is over.
 *
 * @param onActed that answer is over ([com.silencelen.huginn.data.BuddyKeeper.acted])
 */
internal class DeskPlayer(private val out: StateFlow<DeskOut?>, private val state: StateFlow<BuddyState>, private val still: Flow<Boolean>, private val scale: Float, private val onActed: (Long) -> Unit) {
    private class Plays(val sheet: BuddySheet?, val clip: String, val act: Long?, val runs: Boolean, val still: Boolean) {
        val key = listOf(sheet?.key, clip, act, runs, still)
    }

    private var pictures: DeskPictures? = null

    suspend fun follow(shown: MutableStateFlow<Pair<DeskPictures, BuddyStep>?>) =
        combine(out.map { Triple(it?.clip ?: BuddyClips.NOW, it?.runs == true, it?.peeks == true) }.distinctUntilChanged(), state, still) { (clip, runs, peeks), s, still ->
            // What looks over the edge has no other pictures.
            if (peeks && s.peek != null) Plays(s.peek, BuddyClips.NOW, s.act?.id, runs, still)
            else Plays(s.act?.sheet ?: s.sheet, s.act?.clip ?: clip, s.act?.id, runs, still)
        }.distinctUntilChanged { a, b -> a.key == b.key }.collectLatest { p ->
            val steps = p.sheet?.steps(p.clip).orEmpty()
            if (p.sheet != null && steps.isNotEmpty()) {
                val art = pictures?.takeIf { it.sheet.key == p.sheet.key } ?: DeskPictures(p.sheet, scale).also { pictures = it }
                // Where nothing moves it stands as it begins, and its answer to a touch is over at once.
                if (p.still) shown.value = art to steps.first()
                else do for (step in steps) {
                    shown.value = art to step
                    delay(if (p.runs) step.ms / 2 else step.ms)
                } while (p.act == null)
            }
            p.act?.let(onActed)
        }
}
