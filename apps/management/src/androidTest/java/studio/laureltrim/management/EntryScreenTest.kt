package studio.laureltrim.management

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test

class EntryScreenTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    @Test fun employeeUsesAssignedId() {
        screen.waitUntil(10000) { screen.onAllNodes(androidx.compose.ui.test.hasText("Team sign in")).fetchSemanticsNodes().isNotEmpty() }
        screen.onNodeWithText("Employee ID").assertIsDisplayed()
        screen.onNodeWithText("Create an account").assertDoesNotExist()
    }
}
