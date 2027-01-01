package com.silencelen.huginn.data

/**
 * The session that a message is for. ⚠ ITS NAME DOES NOT SAY WHICH ONE IT IS: until the message goes it may have got another name, here or on another device, and the next session may have
 * its name. When it began says it.
 *
 * @param born when it began, or null where the app does not know
 * @param alike what others are called that began in the same second, as several do that are started together
 */
class SentTo(name: String, val born: Long?, private val alike: Set<String> = emptySet()) {
    /** What it is called by now, as far as this app knows. */
    var name: String = name

    /** What it is called in [sessions], or null where it is not among them. Where one of those that are [alike] is not either, a new name may be that one's. */
    fun nameIn(sessions: List<Session>): String? {
        if (sessions.any { it.name == name && (born == null || it.createdAt == born) }) return name
        val (known, new) = sessions.filter { born != null && it.createdAt == born }.partition { it.name in alike }
        return new.singleOrNull()?.name?.takeIf { known.size == alike.size }
    }

    /** Whether its name is another one's in [sessions]. */
    fun nameTaken(sessions: List<Session>): Boolean = born != null && sessions.any { it.name == name && it.createdAt > 0 && it.createdAt != born }

    /**
     * Sends to it, by [does] with its name. Where that only is not its name any more, once more with the one it has ([name] from then on): nothing was typed the first time. When it began goes
     * along where the message had to wait ([waited]), for another one can have its name by then. What the server had already is never sent again.
     */
    suspend fun <T> sends(client: HuginnClient, waited: Boolean, does: suspend (name: String, since: Long?) -> T): T {
        // ⚠ The name that it goes with: where this app itself gives it another one meanwhile, [name] is that already when the answer comes.
        val went = name
        return try {
            does(went, born.takeIf { waited })
        } catch (e: HuginnClient.HuginnException) {
            val now = if (notThere(e) && !over(e)) runCatching { client.sessions() }.getOrNull()?.let(::nameIn) else null
            if (now == null || now == went) throw e
            name = now
            does(now, born)
        }
    }

    companion object {
        /** The session [name], as [sessions] have it. */
        fun of(name: String, sessions: List<Session>): SentTo {
            val born = sessions.firstOrNull { it.name == name }?.createdAt?.takeIf { it > 0 } ?: return SentTo(name, null)
            return SentTo(name, born, sessions.mapNotNull { if (it.createdAt == born && it.name != name) it.name else null }.toSet())
        }

        /** Whether the server says with [e] that it knows no session of that name, or another one, or that it is over. A page that is gone is a 404 as well. */
        fun notThere(e: Throwable?): Boolean = e is HuginnClient.HuginnException && (e.code == 404 || replaced(e))

        /** Another one has that name, or can have it: see [over]. */
        fun replaced(e: Throwable?): Boolean = e is HuginnClient.HuginnException && e.reason == "replaced" || over(e)

        /** The server had the message, and the session that it was for went before it was sent there. That one is over, whoever is called that now, and what may have been typed went with it. */
        private fun over(e: Throwable?): Boolean = e is HuginnClient.HuginnException && e.code == 410
    }
}
