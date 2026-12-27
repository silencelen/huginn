package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyCredit
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddyPlaces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What is said of the town the buddy's garden is in, and in the search for one. */
object BuddyTownWords {
    const val TITLE = "Buddy's town"
    const val NOT_SET = "Not set"

    /** Under the title: while the server has not said yet, without a town, and with one. */
    const val WHAT = "The town whose light and weather its garden has."
    const val WITHOUT = "Its garden goes by your server's clock and the seasons. Give it a town, and it has the light and the weather there."
    const val WITH = "Its garden has the light and the weather of this town."

    const val FIELD = "Name of a town"
    const val NONE = "No town of that name."
    const val AGAIN = "Try again"

    /** The way to take the town away, and what its garden goes by then. */
    const val NO_TOWN = "No town"
    const val CLOCK = "Its garden goes by your server's clock and the seasons."

    /** What is told to whom, before anybody types. */
    const val TOLD = "The weather comes from Open-Meteo, a free service. Your server tells it the name you look for and roughly where the town is, and nothing else."

    /** Beside whose data that is: what has become of them here. */
    const val DRAWN = "Huginn draws the garden from it."

    /** Where people say the state a town is in, and not the country. */
    private val BY_STATE = setOf("United States", "Canada", "Australia")

    /** A town as somebody would say which one they mean: "Oslo, Norway", or "Portland, Maine". */
    fun where(place: BuddyPlace): String {
        val (area, country) = around(place)
        return listOfNotNull(place.name, if (place.country in BY_STATE) area ?: country else country ?: area).joinToString(", ")
    }

    /** What tells it from the others of its name in a list: "Maine, United States". */
    fun beside(place: BuddyPlace): String = around(place).toList().filterNotNull().joinToString(", ")

    /** The area and the country it is in. Neither says once more what stands there already. */
    private fun around(place: BuddyPlace): Pair<String?, String?> =
        place.area?.takeIf { it != place.name && it != place.country } to place.country?.takeIf { it != place.name }

    /** How many there are of a name. */
    fun many(towns: Int): String = when (towns) {
        0 -> NONE
        1 -> "1 town"
        else -> "$towns towns"
    }
}

/**
 * The search for the town of the buddy's garden: what has been typed, the towns there are of that name, and the one that is
 * picked. A client whose screen is made anew when a phone is turned keeps this beside it.
 *
 * ⚠ AN ANSWER STANDS UNDER THE NAME IT WAS ASKED FOR, AND UNDER NO OTHER. What has been asked is called back when somebody
 * types on, and an answer that comes all the same is let go of.
 *
 * What is typed is the name of a place, and says where somebody is. It goes to the server, and into no log.
 *
 * @param towns the towns of a name, or why there are none to pick from. Neither: its server has been left meanwhile
 * @param set gives the garden a town, or none, and says why it could not
 * @param pauseMs for so long nobody has typed when it asks
 */
class BuddyTownSearch(
    private val scope: CoroutineScope,
    private val towns: suspend (String) -> Pair<BuddyPlaces?, String?>,
    private val set: suspend (BuddyPlace?) -> String?,
    private val pauseMs: Long = PAUSE_MS,
) {
    constructor(keeper: BuddyKeeper, scope: CoroutineScope) : this(scope, keeper::towns, keeper::place)

    /**
     * @param typed what stands in the field
     * @param of the name the [places] are of: that is not what stands in the field while somebody types on
     * @param places null: nobody has said yet which there are
     * @param credit whose data they are
     * @param asks which there are is being asked just now
     * @param sets one of them is being set
     * @param wrong why the last of these came to nothing
     */
    data class State(
        val typed: String = "",
        val of: String = "",
        val places: List<BuddyPlace>? = null,
        val credit: List<BuddyCredit> = emptyList(),
        val asks: Boolean = false,
        val sets: Boolean = false,
        val wrong: String? = null,
        /** How often it had been opened by then. */
        internal val times: Int = 0,
    ) {
        internal val name: String get() = typed.trim()

        /** The [places] are those of what stands in the field. */
        val current: Boolean get() = places != null && of == name

        /** Which towns there are of what stands in the field is still to come. */
        val due: Boolean get() = name.length >= SHORTEST && !current && wrong == null
    }

    private val _state = MutableStateFlow<State?>(null)

    /** Null: nobody is looking for a town. */
    val state: StateFlow<State?> = _state.asStateFlow()

    private var times = 0
    private var asking: Job? = null

    fun open() { if (_state.value == null) _state.value = State(times = ++times) }

    /** Nobody is looking for a town any more. One that has been picked is set all the same. */
    fun close() {
        asking?.cancel()
        _state.value = null
    }

    /** This stands in the field now. Its towns are asked for when nobody has typed for a while. */
    fun type(text: String) {
        val was = _state.value ?: return
        val now = was.copy(typed = line(text))
        if (now.name == was.name) { _state.update { it?.copy(typed = now.typed) }; return }
        asking?.cancel()
        val asks = now.name.length >= SHORTEST
        // What was there stays until there is something else, so that nothing moves meanwhile.
        _state.update { it?.copy(typed = now.typed, places = if (asks) it.places else null, asks = false, wrong = null) }
        if (asks && !now.current) asking = scope.launch { delay(pauseMs); ask(now.name) }
    }

    /** Now, without waiting: somebody has pressed Enter, or tries again. */
    fun now() {
        val s = _state.value ?: return
        if (s.asks || s.current || s.name.length < SHORTEST) return
        asking?.cancel()
        asking = scope.launch { ask(s.name) }
    }

    private suspend fun ask(name: String) {
        about(name) { it.copy(asks = true, wrong = null) }
        val (there, why) = towns(name)
        about(name) { it.copy(asks = false, of = name, places = there?.places, credit = there?.credit.orEmpty(), wrong = why) }
    }

    /** Changes what there is to see, unless something else stands in the field by now. */
    private fun about(name: String, change: (State) -> State) = _state.update { if (it != null && it.name == name) change(it) else it }

    /** The garden is in [place] from now on, or in no town when null. With that the search is over, unless it could not be set. */
    fun pick(place: BuddyPlace?) {
        val was = _state.value ?: return
        if (was.sets) return
        asking?.cancel()
        _state.update { it?.copy(sets = true, asks = false, wrong = null) }
        scope.launch {
            val why = set(place)
            // Closed and opened again meanwhile, it is another search.
            _state.update { if (it == null || it.times != was.times) it else if (why == null) null else it.copy(sets = false, wrong = why) }
        }
    }

    companion object {
        /** So many letters a name has at least before it is asked for, and at most: a server takes none that are shorter or longer. */
        const val SHORTEST = 2
        const val LONGEST = 80
        const val PAUSE_MS = 400L

        /** This [text] as it can stand in the field: a line break in it is a blank there, letter for letter, and at its end there is a whole letter. */
        fun line(text: String): String {
            // An emoji is two of them.
            val long = if (text.length > LONGEST && text[LONGEST - 1].isHighSurrogate()) LONGEST - 1 else LONGEST
            return text.take(long).map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }.joinToString("")
        }
    }
}
