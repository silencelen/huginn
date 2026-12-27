package com.silencelen.huginn.ui.buddy

/**
 * Something the app wants to know of its person, in the buddy's words, with a yes and a no under it. It comes after
 * everything the buddy says and asks itself.
 */
class BuddyQuestion(val words: String, val onAnswer: (Boolean) -> Unit)
