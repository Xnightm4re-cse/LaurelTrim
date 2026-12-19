package studio.laureltrim.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import studio.laureltrim.domain.SalonRules

class SearchFieldTest {
    @get:Rule val compose = createComposeRule()

    private fun verifySearchFlow(darkTheme: Boolean) {
        val customers = listOf("Imran Sarkar", "Tariq Hasan")
        compose.setContent {
            SalonTheme(darkTheme = darkTheme) {
                val queryState = rememberTextFieldState()
                var search by remember { mutableStateOf("") }
                LaunchedEffect(queryState) {
                    snapshotFlow { queryState.text.toString().trim() }
                        .distinctUntilChanged()
                        .collectLatest { trimmed ->
                            if (trimmed == search) return@collectLatest
                            delay(280)
                            search = trimmed
                        }
                }
                Column {
                    SalonSearchField(
                        state = queryState,
                        label = "Search customers",
                        placeholder = "Name, phone, email or ID",
                        onSearch = { search = queryState.text.toString().trim() },
                        onClear = { search = "" }
                    )
                    customers
                        .filter { search.isBlank() || it.contains(search, ignoreCase = true) }
                        .forEach { Text(it) }
                }
            }
        }

        compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        compose.onNodeWithText("Imran Sarkar").assertIsDisplayed()
        compose.onNodeWithText("Tariq Hasan").assertIsDisplayed()

        compose.onNodeWithText("Search customers").performClick()
        compose.onNodeWithText("Search customers").performTextInput("Imran")

        compose.onNodeWithText("Imran").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").assertIsDisplayed()

        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Tariq Hasan")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Imran Sarkar").assertIsDisplayed()
        compose.onNodeWithText("Imran").assertIsDisplayed()

        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Tariq Hasan")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Imran Sarkar").assertIsDisplayed()
    }

    @Test fun searchFiltersAndClearsInDarkTheme() = verifySearchFlow(darkTheme = true)
    @Test fun searchFiltersAndClearsInLightTheme() = verifySearchFlow(darkTheme = false)

    @Test
    fun tierAndActivityDropdownsUpdateStateResetPageAndChangeCacheKey() {
        var latestPage = 2
        var latestQuery = ""
        compose.setContent {
            SalonTheme(darkTheme = true) {
                var tierFilter by remember { mutableStateOf("") }
                var inactivity by remember { mutableStateOf("") }
                var page by remember { mutableIntStateOf(2) }
                val filter = SalonRules.peopleFilter(search = "", page = page, tier = tierFilter, inactiveDays = inactivity)
                val queryJson = peopleQueryJson(filter).toString()
                latestPage = page
                latestQuery = queryJson
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1f)) {
                            Select(
                                "Tier",
                                listOf(Choice("", "All Tiers"), Choice("REGULAR", "Regular"), Choice("PREMIUM", "Premium"), Choice("ELITE", "Elite")),
                                tierFilter
                            ) {
                                tierFilter = it
                                page = 0
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            Select(
                                "Activity",
                                listOf(Choice("", "All Customers")) + listOf(30, 60, 90, 180).map { Choice(it.toString(), "Inactive $it d") },
                                inactivity
                            ) {
                                inactivity = it
                                page = 0
                            }
                        }
                    }
                    Text("PAGE=$page")
                }
            }
        }

        val initialQuery = latestQuery
        assertEquals(2, latestPage)

        compose.onNodeWithText("Tier · All Tiers").performClick()
        compose.onNodeWithText("Regular").performClick()
        compose.onNodeWithText("Tier · Regular").assertIsDisplayed()
        assertEquals(0, latestPage)
        val regularQuery = latestQuery
        assertNotEquals(initialQuery, regularQuery)

        compose.onNodeWithText("Tier · Regular").performClick()
        compose.onNodeWithText("Premium").performClick()
        compose.onNodeWithText("Tier · Premium").assertIsDisplayed()
        val premiumQuery = latestQuery
        assertNotEquals(regularQuery, premiumQuery)

        compose.onNodeWithText("Tier · Premium").performClick()
        compose.onNodeWithText("Elite").performClick()
        compose.onNodeWithText("Tier · Elite").assertIsDisplayed()
        val eliteQuery = latestQuery
        assertNotEquals(premiumQuery, eliteQuery)

        compose.onNodeWithText("Activity · All Customers").performClick()
        compose.onNodeWithText("Inactive 30 d").performClick()
        compose.onNodeWithText("Activity · Inactive 30 d").assertIsDisplayed()
        assertEquals(0, latestPage)
        assertNotEquals(eliteQuery, latestQuery)
    }
}
