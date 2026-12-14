package studio.laureltrim.management

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class EntryScreenTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test fun employeeUsesAssignedId() {
        screen.waitUntil(10000) { screen.onAllNodes(hasText("Team Sign In")).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Staff & Management Portal").assertIsDisplayed()
        screen.onNodeWithText("Employee ID (e.g. LT-1001)").assertIsDisplayed()
        screen.onNodeWithText("Password").assertIsDisplayed()
        screen.onNodeWithText("Sign In").assertIsDisplayed().assertIsNotEnabled()
        screen.onNodeWithText("Create an account").assertDoesNotExist()
        screen.onNodeWithText("Forgot password?").assertDoesNotExist()
    }
}
