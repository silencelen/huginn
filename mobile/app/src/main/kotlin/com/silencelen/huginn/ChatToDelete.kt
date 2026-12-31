package com.silencelen.huginn

/** A chat somebody wants deleted, and what it was called as they said so: the question goes on naming that one, whatever the list does under it. */
internal data class ChatToDelete(val id: String, private val title: String?) {
    val name: String get() = title?.takeIf { it.isNotBlank() } ?: "Untitled"
}
