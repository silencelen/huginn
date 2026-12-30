package com.silencelen.huginn.ui

import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.HuginnClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What is known of a list that has no rows: whether a server has said that it is empty, and else what kept it from saying so.
 *
 * ⚠ AN EMPTY LIST IS ONLY CALLED EMPTY WHEN A SERVER HAS SAID SO. "No sessions. Start one" over a server that could not be reached told
 * people that theirs were gone.
 */
data class ListStanding(
    val loaded: Boolean = false,
    /** What went wrong, as a sentence of [LinkWords]' or of the server's own. Null while nothing has. */
    val trouble: String? = null,
    /** What the network said, for whoever wants to know. */
    val cause: String? = null,
) {
    /** The address or the token is missing or wrong: trying again changes nothing. */
    val inSettings: Boolean get() = trouble == LinkWords.NO_TOKEN || trouble == LinkWords.TOKEN_REFUSED || trouble == HuginnClient.NO_ROUTE

    /** Somebody may be in between, or the server is too old to say that it is the right one: nobody is asked to try that again. */
    val refused: Boolean get() = trouble != null && DaemonTls.refusal(trouble.replaceFirstChar(Char::lowercaseChar)) != null
}

/** The standing of each list, by its name. */
class ListStandings {
    private val _of = MutableStateFlow<Map<String, ListStanding>>(emptyMap())
    val of: StateFlow<Map<String, ListStanding>> = _of.asStateFlow()

    /** A server has answered with [list], with rows or without. */
    fun came(list: String) = _of.update { it + (list to ListStanding(loaded = true)) }

    /** It did not. What a server has said before stays said: the list stands as it was. [absent] is a server that has no such list (404). */
    fun failed(list: String, e: Throwable, absent: Boolean = false) {
        if (e is CancellationException) return
        if (absent && e is HuginnClient.HuginnException && e.code == 404) return came(list)
        val said = LinkWords.of(e, LinkWords.NOT_REACHED)
        val cause = e.message?.trim()?.takeIf { it.isNotEmpty() && !it.equals(said, ignoreCase = true) && e !is HuginnClient.HuginnException }
        _of.update { if (it[list]?.loaded == true) it else it + (list to ListStanding(trouble = said, cause = cause)) }
    }

    /** The same server is asked at another address: what was wrong with the last one says nothing of this one. */
    fun asksElsewhere() = _of.update { it.filterValues(ListStanding::loaded) }

    /** Another server is asked from here on. */
    fun forget() { _of.value = emptyMap() }

    companion object {
        const val SESSIONS = "sessions"
        const val CHATS = "chats"
        const val ROUNDS = "rounds"
        const val DEVICES = "devices"
    }
}
