package studio.laureltrim.presentation

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class LayoutTest {
    @get:Rule val compose = createComposeRule()
    private fun dashboardAt(size: DpSize, darkTheme: Boolean = false) {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                SalonTheme(darkTheme = darkTheme) { Column { Hero("Membership", "Premium", "Your digital membership")
                    Panel { Detail("Next appointment", "Service and stylist") } } }
            }
        }
        compose.onNodeWithText("Premium").assertIsDisplayed()
        compose.onNodeWithText("Next appointment").assertIsDisplayed()
    }
    @Test fun compactPhoneLight() = dashboardAt(DpSize(320.dp, 640.dp), darkTheme = false)
    @Test fun compactPhoneDark() = dashboardAt(DpSize(320.dp, 640.dp), darkTheme = true)
    @Test fun tablet() = dashboardAt(DpSize(800.dp, 1024.dp), darkTheme = false)
}
