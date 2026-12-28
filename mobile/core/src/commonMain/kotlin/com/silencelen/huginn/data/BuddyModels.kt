package com.silencelen.huginn.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder

/*
 * The buddy: the small creature that lives on this server (`/v1/buddy`).
 *
 * THE SERVER DRAWS IT. A client is given finished pictures and the order to show
 * them in, so it holds no art and no rules about what a mood looks like, every
 * client shows the same buddy, and new art needs no new app.
 *
 * EVERY FIELD DEFAULTED, and the words the daemon picks from (`pose`, `mood`,
 * `stage`, a tier) kept as strings: a newer daemon's new word is a word this
 * client has no picture or sentence of its own for, never a failed decode.
 */

/** `GET /v1/buddy`, and what most of its verbs answer with. Times are epoch milliseconds. */
@Serializable
data class BuddyView(
    /** Which family: the same for as long as this server's buddies follow one another. */
    val family: String = "",
    val hatched: Boolean = false,
    /** An egg is there to be hatched: the server's first, or the one an old buddy laid. */
    val canHatch: Boolean = false,
    val egg: BuddyEgg? = null,
    /** The first egg of a server is brought by Huginn, and nobody has seen that yet. Null: it is there, or there is no first one to wait for. */
    val comes: BuddyComes? = null,
    val buddy: Buddy? = null,
    val sheets: BuddySheetKeys = BuddySheetKeys(),
    val hush: BuddyHush? = null,
    /** The last few things it said, oldest first. */
    val lines: List<BuddyLine> = emptyList(),
    val treat: BuddyTreat? = null,
    /** Something it would like to make, and has asked its person about. */
    val idea: BuddyIdea? = null,
    val settings: BuddySettings = BuddySettings(),
    val routes: BuddyRoutes = BuddyRoutes(),
    /** What giving a treat of each size costs, in the daemon's words; null where there is nothing to say. */
    val warnings: Map<String, String?>? = null,
    /** What there is to be seen in the garden that nobody has seen yet: [GOODBYE], [COMING], [PARTY], [CAKE], [STORY], [LEAVING], [LANTERNS], [ROCKETS] or [TELLING]. */
    val waits: String? = null,
    /** The trip it is on. Null: it is at home. */
    val outing: BuddyOuting? = null,
    /** What it is at at home, where it builds something. Null: nothing, or this server has no word of it. */
    val busy: BuddyBusy? = null,
    /** It is thinking of something to say, or making something, right now. */
    val speaking: Boolean = false,
    /** False: its words have no way to come (no plan signed in, nothing left of it, or a route that is not set up), so it can neither talk nor take a treat. */
    val ready: Boolean = true,
    /** What there is to say of the town its garden is in ([BuddySettings.place]). Null: it is in none. */
    val town: BuddyTown? = null,
) {
    /**
     * It looks to the right, at what it does on its trip or at home: the picture of the small meadow has what it holds on that side
     * of it. With a sign in its hands it does not: what is on that would be back to front.
     */
    val looksRight: Boolean get() = (outing?.right == true || busy?.right == true) && buddy?.mood?.sign == null

    companion object {
        /** An old one is to climb to its nest. */
        const val GOODBYE = "goodbye"

        /** The buddy has grown. */
        const val PARTY = "party"

        /** It is so many years since they met. */
        const val CAKE = "cake"

        /** It is the longest night, and they are still to be lit. */
        const val LANTERNS = "lanterns"

        /** It leaves for a trip, comes home from that, and has something to tell of it. */
        const val LEAVING = "leaving"
        const val COMING = "coming"
        const val STORY = "story"

        /** It has some to light for something large that was done, and an old one has something to tell. */
        const val ROCKETS = "rockets"
        const val TELLING = "telling"
    }
}

/**
 * Its trip number [seq], in short: the land it goes [to] and how far it has come with that, both by the server's words
 * ([GardenOuting]). What it [does] there now, and whether it looks to the [right] for it. Null: it is not there.
 * And the games it [plays] there with whoever comes, by the server's words for them.
 */
@Serializable
data class BuddyOuting(val seq: Long = 0, val to: String = "", val phase: String = "", val does: String? = null, val right: Boolean = false, val plays: List<String> = emptyList()) {
    /** It is away from home: not while it stands there still with its bundle. */
    val isOut: Boolean get() = phase.isNotEmpty() && phase != GardenOuting.PACKED
}

/**
 * What it [does] at home, by the server's word for it ([GardenBusy]), whether it looks to the [right] for that, and which of its houses it is
 * [inside]. Null: it is out of doors, or this server does not say.
 */
@Serializable
data class BuddyBusy(val does: String = "", val right: Boolean = false, val inside: String? = null) {
    /** It is in one of its houses. One that looks out of a window is, whatever the server says of that. */
    val isInside: Boolean get() = inside != null || does == GardenBusy.WATCHES

    /** The same, and nobody plays with it: it does not come out for that. */
    val staysInside: Boolean get() = isInside && does !in GardenBusy.LEAVES
}

@Serializable
data class BuddyComes(val seq: Long = 0)

@Serializable
data class BuddyEgg(val laidAt: Long = 0, /** It rests until then. */ val hatchesAt: Long = 0)

@Serializable
data class Buddy(
    val name: String = "",
    val generation: Int = 1,
    val stage: String = "",
    /** How full its life book is, 0 to 100. */
    val life: Int = 0,
    val bornAt: Long = 0,
    val parts: Map<String, BuddyPart> = emptyMap(),
    val rarity: BuddyRarity = BuddyRarity(),
    val shimmer: Boolean = false,
    val mood: BuddyMood? = null,
    val dressed: String? = null,
    /** The clothes it may wear. */
    val wardrobe: List<String> = emptyList(),
    /** The name it has found for its person. Null: none yet. */
    val calls: String? = null,
    /** What it hums when somebody pets it, as the notes of a tune ([GardenWork.notes]). Null: there is none yet. */
    val hums: List<List<JsonPrimitive>>? = null,
)

@Serializable
data class BuddyPart(val id: String = "", val tier: String = "")

@Serializable
data class BuddyRarity(val score: Int = 0, val tier: String = "")

@Serializable
data class BuddyMood(
    val pose: String = "",
    val mood: String = "",
    /** What is left of the account's five hours, in percent, or of its week once that is nearly spent. Null: not known yet. */
    val energy: Int? = null,
    val weather: String = "",
    /** What it has on by itself: its [HELMET]. */
    val outfit: String? = null,
    /** How many prompts are waiting, while its sign is up. */
    val sign: Int? = null,
    /** A prompt has waited long: it wants to come out of its panel and wave. */
    val popOut: Boolean = false,
    /** That, or it is lonely: somebody is there, and has not touched it for hours. */
    val wander: Boolean = false,
    /** Nothing keeps it from a walk now and then. */
    val stroll: Boolean = false,
    /** It is busy with something of its own, or reads to its egg: in the garden it stays at the place it likes best for that. */
    val settled: Boolean = false,
    /** It feels like playing. While it takes a nap it mostly does not: then it looks at its ball, and that is all. */
    val keen: Boolean = true,
    /** Why it feels as it does, as the server's word for that. Empty: this server does not say. */
    val why: String = "",
) {
    /** What it does of its own, by its [pose], at the place it has thought of for that: as it begins something else that can be another place. Null: it goes about. */
    val own: String? get() = pose.takeIf { settled }

    companion object {
        /** On its head, over whatever else it would have there, for as long as something is wrong on the server. */
        const val HELMET = "helmet"

        /** Its [pose] while there is nothing to do and nothing to worry about, and while it takes a nap. */
        const val IDLE = "idle"
        const val NAPPING = "napping"
    }
}

/**
 * The names of the pictures to show now. The same key is always the same
 * pictures, so a client fetches a sheet only when it does not hold that key.
 */
@Serializable
data class BuddySheetKeys(
    val buddy: String? = null,
    val egg: String? = null,
    /** The same buddy looking over an edge. */
    val peek: String? = null,
    val meadow: String? = null,
    /** Huginn, and the cloth it brings the first egg in, while that is still to [BuddyView.comes]. */
    val raven: String? = null,
    val cloth: String? = null,
)

@Serializable
data class BuddyHush(val until: Long = 0)

@Serializable
data class BuddyLine(val seq: Long = 0, val at: Long = 0, val text: String = "")

/** The last treat: `cooking`, then `done` with what it made, or `failed`. */
@Serializable
data class BuddyTreat(
    val seq: Long = 0,
    val size: String = "",
    val state: String = "",
    val at: Long = 0,
    val doneAt: Long = 0,
    val work: BuddyWork? = null,
    /** Why it made nothing, in words for the person who gave it. */
    val error: String? = null,
    /** Nobody gave it: it makes something by itself. */
    val own: Boolean = false,
    /** It has brought that home from a journey. */
    val trip: Boolean = false,
)

/** Its question, in its own words, and the [size] of the treat that takes. It is over once somebody has answered it. */
@Serializable
data class BuddyIdea(val seq: Long = 0, val at: Long = 0, val text: String = "", val size: String = "")

@Serializable
data class BuddyWork(val id: String = "", val kind: String = "", val title: String = "", val building: String = "")

@Serializable
data class BuddySettings(
    /** Where its words come from: `plan` or `api`. */
    val route: String = "plan",
    /** The zone its days and nights go by. */
    val tz: String? = null,
    /** The town its garden is in, once somebody has set one. */
    val place: BuddyPlace? = null,
    /** The zone its garden goes by: that of its town, else the server's. Null: that is nowhere. [UNSAID]: this server does not say, and has no towns. */
    val zone: String? = UNSAID,
) {
    companion object {
        const val UNSAID = ""
    }
}

/** A town: the area and the country it is in, where those are known, where it lies, in degrees, and its zone. */
@Serializable
data class BuddyPlace(
    val name: String = "", val area: String? = null, val country: String? = null,
    val north: Double = 0.0, val east: Double = 0.0, val tz: String = "",
)

/** Whose data something is made from, in the words they ask for, and where those lead. */
@Serializable
data class BuddyCredit(val text: String = "", val url: String = "")

/** `GET /v1/buddy/places`: the towns there are of a name. */
@Serializable
data class BuddyPlaces(val places: List<BuddyPlace> = emptyList(), val credit: List<BuddyCredit> = emptyList())

/** The town its garden is in, as far as somebody has to say whose data that is made from. */
@Serializable
data class BuddyTown(val credit: List<BuddyCredit> = emptyList())

@Serializable
data class BuddyRoutes(val plan: Boolean = true, val api: Boolean = false)

/**
 * `GET /v1/buddy/sheet`: every picture once, and clips over the pictures.
 *
 * A picture is [size] strings of [size] letters, `.` see-through; [palette] turns
 * a letter into `#rrggbb`. A step of a clip is `[picture, milliseconds]` or
 * `[picture, milliseconds, dx, dy]`, where dx and dy move the picture on the
 * client's own ground, in picture pixels, up being negative. A flag says which of
 * its pixels stands on a roof, its [foot], and a cloth also by which it is held, its [knot].
 */
@Serializable
data class BuddySheet(
    val key: String = "",
    val size: Int = 32,
    val palette: Map<String, String> = emptyMap(),
    val frames: List<List<String>> = emptyList(),
    val clips: Map<String, List<List<Double>>> = emptyMap(),
    val foot: List<Int> = emptyList(),
    val knot: List<Int> = emptyList(),
)

/**
 * `GET /v1/buddy/sheet?of=meadow`: what the buddy stands in where there is room for it, by day or
 * by [night], with the season's own [air] or a storm's. [rows] are [tall] strings of [wide] letters,
 * each a colour of [palette], and more of them than any client shows: it cuts out what fits.
 */
@Serializable
data class BuddyMeadow(
    val key: String = "",
    val night: Boolean = false,
    val wide: Int = 0,
    val tall: Int = 0,
    /** The first row of grass, and the column the buddy stands on. */
    val turf: Int = 0,
    val stand: Int = 0,
    /** The row of its feet, where it stands right for what is there with it. 0: this server does not say. */
    val feet: Int = 0,
    /** The colour of the plain grass, one for words on it, and one for the ground under its feet. */
    val ground: String = "",
    val ink: String = "",
    val shade: String = "",
    /** [GardenPicture.STORM] or [GardenPicture.FOG] while there is something wrong on the server. Else what it is like in the town its garden is in, by one of the other words of [GardenPicture]. */
    val weather: String? = null,
    val air: List<GardenAir> = emptyList(),
    val palette: Map<String, String> = emptyMap(),
    val rows: List<String> = emptyList(),
)

/** `POST /v1/buddy/treat`, and a yes to its idea: started, or a warning that needs a yes first. */
@Serializable
data class BuddyTreatAnswer(
    val needsConfirm: Boolean = false,
    val warning: String? = null,
    val treat: BuddyTreat? = null,
)

/**
 * The buddy in the watch digest. Null there means no buddy has hatched, or the
 * daemon has none. Only its news wakes a parked client (a line, a treat, an idea, growing
 * up, the egg, popping out); [pose], [mood], [sheet] and [wander] ride along with
 * whatever else changed.
 */
@Serializable
data class WatchBuddy(
    val name: String = "",
    val generation: Int = 1,
    val stage: String = "",
    val pose: String = "",
    val mood: String = "",
    val popOut: Boolean = false,
    val wander: Boolean = false,
    val sheet: String? = null,
    val line: BuddyLine? = null,
    val treat: BuddyTreat? = null,
    /** The [BuddyIdea.seq] of the one it asks about. */
    val idea: Long? = null,
    val egg: Boolean = false,
    /** That one can hatch now. Null: this server does not say. */
    val canHatch: Boolean? = null,
    /** What it would call its person for. Null: nothing, or this server does not say. */
    val calls: BuddyCalls? = null,
)

/**
 * What a phone may say of the buddy while nobody has it open.
 *
 * @param egg one can hatch
 * @param made what it has made by itself and nobody has seen yet
 * @param idea what it asks
 * @param quiet not now: it is night there, it is to be quiet, or somebody is there and sees it
 */
@Serializable
data class BuddyCalls(val egg: Boolean = false, val made: BuddyWork? = null, val idea: BuddyLine? = null, val quiet: Boolean = false)

/**
 * The digest's buddy, or null for one this client cannot read. A digest is decoded whole
 * or not at all, and a creature in the corner must not cost the prompts that wait in it.
 */
internal object WatchBuddyOrNull : KSerializer<WatchBuddy?> {
    private val strict = WatchBuddy.serializer().nullable
    override val descriptor: SerialDescriptor = strict.descriptor

    override fun serialize(encoder: Encoder, value: WatchBuddy?) = strict.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): WatchBuddy? {
        val input = decoder as? JsonDecoder ?: return strict.deserialize(decoder)
        val sent = input.decodeJsonElement()
        return runCatching { input.json.decodeFromJsonElement(strict, sent) }.getOrNull()
    }
}
