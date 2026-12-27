package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the view model starts while it is being made begins when it is whole.
 *
 * Its scope begins what is launched on it AT ONCE, on the thread that makes the view model, and goes on until something has to
 * be waited for. Settings that have been read before answer without a wait, so the start could reach a field that stands further
 * down in the class and was not there yet: a null where Kotlin knows of none, and the app was gone. Posted (`Dispatchers.Main`), it
 * runs when that thread is free again, wherever the next field is put.
 *
 * NOTE this module is on org.junit, whose argument order is (message, expected, actual).
 */
class ViewModelStartTest {
    private val source: String by lazy {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        File(root, "app/src/main/kotlin/com/silencelen/huginn/ui/HuginnViewModel.kt").readText().substringAfter("\nclass HuginnViewModel(").substringBefore("\n}\n")
    }

    @Test
    fun `nothing that the class starts as it is made begins before it is whole`() {
        val starts = Regex("\n    init \\{\n(.*?)\n    \\}\n", RegexOption.DOT_MATCHES_ALL).findAll(source).map { it.groupValues[1] }.toList()
        assertTrue("the start is not found any more", starts.any { "ready.value = true" in it })
        val begun = starts.flatMap { Regex("viewModelScope\\.launch[^\n]*").findAll(it).map { m -> m.value } }
        assertTrue("the start launches nothing any more", begun.isNotEmpty())
        assertEquals("these begin while fields further down are not made yet", emptyList<String>(), begun.filterNot { it.startsWith("viewModelScope.launch(Dispatchers.Main) {") })
    }
}
