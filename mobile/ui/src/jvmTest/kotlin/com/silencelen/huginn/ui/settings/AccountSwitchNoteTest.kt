package com.silencelen.huginn.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Account
import com.silencelen.huginn.data.Autoswitch
import com.silencelen.huginn.data.LoginSession
import com.silencelen.huginn.data.LoginState
import com.silencelen.huginn.data.SavedAccount
import com.silencelen.huginn.ui.AccountNotes
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** The switch by hand, as both apps' settings have it: whoever presses "Use" is told what the sessions that run do now. */
@OptIn(ExperimentalTestApi::class)
class AccountSwitchNoteTest {
    private class Host(val refuses: String? = null) : AccountsIo {
        var active = "first"
        override suspend fun account() = Account(loggedIn = true, email = "$active@example.com")
        override suspend fun savedAccounts() = listOf("first", "second").map { SavedAccount(slug = it, email = "$it@example.com", isActive = it == active) }
        override suspend fun autoswitch() = Autoswitch()
        override suspend fun refreshAccount(slug: String) = "ok"
        override suspend fun activateAccount(slug: String) {
            refuses?.let { error(it) }
            active = slug
        }
        override suspend fun forgetAccount(slug: String) = Unit
        override suspend fun startLogin(email: String?) = LoginSession()
        override suspend fun submitLoginCode(code: String) = LoginState()
    }

    private val said = "Now signed in as second@example.com. Running sessions stop at one of their next steps, and then ask how to go on."

    private fun pressed(host: Host, then: (count: (String) -> Int) -> Unit) = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = true) {
                Box(Modifier.width(380.dp).verticalScroll(rememberScrollState())) { AccountsEditor(host, openLink = { true }) }
            }
        }
        waitForIdle()
        assertEquals(0, onAllNodesWithText(said).fetchSemanticsNodes().size)
        // The active one has none: this is the other's.
        onNodeWithText("Use").performClick()
        waitForIdle()
        then { onAllNodesWithText(it).fetchSemanticsNodes().size }
    }

    @Test
    fun `it says that they stop and ask`() = pressed(Host()) { count ->
        assertEquals(said, AccountNotes.switched("second@example.com"))
        assertEquals(1, count(said))
        assertEquals(1, count("Signed in: second@example.com"))
    }

    @Test
    fun `a switch the server refuses says why and nothing of a switch`() = pressed(Host("its login has expired: sign in again")) { count ->
        assertEquals(1, count("its login has expired: sign in again"))
        assertEquals(0, count(said))
    }
}
