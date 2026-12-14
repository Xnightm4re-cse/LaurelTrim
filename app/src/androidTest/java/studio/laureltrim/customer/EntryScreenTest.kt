package studio.laureltrim.customer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test

class EntryScreenTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test fun customerCanOpenRegistrationAndRecovery() {
        screen.waitUntil(10000) { screen.onAllNodes(androidx.compose.ui.test.hasText("Welcome back")).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Create an account").performClick()
        screen.onNodeWithText("Full name").assertIsDisplayed()
        screen.onNodeWithText("Back to sign in").performClick()
        screen.onNodeWithText("Forgot password?").performClick()
        screen.onNodeWithText("Recover your account").assertIsDisplayed()
    }
}
