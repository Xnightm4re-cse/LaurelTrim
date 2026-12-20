package studio.laureltrim.presentation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import studio.laureltrim.contract.ChangeSignal
import studio.laureltrim.contract.SalonWorkspace
import studio.laureltrim.contract.canonicalJson
import studio.laureltrim.contract.obj
import studio.laureltrim.contract.rows
import studio.laureltrim.contract.str
import studio.laureltrim.domain.AppointmentQuote
import studio.laureltrim.domain.AppointmentRequest
import studio.laureltrim.domain.Appointments
import studio.laureltrim.domain.BookingGateway
import studio.laureltrim.domain.SalonRules
import studio.laureltrim.domain.Session

class SearchFieldTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private data class SeedCustomer(
        val id: String,
        val name: String,
        val phone: String,
        val email: String,
        val tier: String,
        val inactiveDays: Int
    )

    private val seedCustomers = listOf(
        SeedCustomer("c-reg", "Imran Sarkar", "+8801711000001", "imran@example.com", "REGULAR", inactiveDays = 5),
        SeedCustomer("c-prem", "Nadia Rahman", "+8801711000002", "nadia@example.com", "PREMIUM", inactiveDays = 10),
        SeedCustomer("c-elite", "Farhan Kabir", "+8801711000003", "farhan@example.com", "ELITE", inactiveDays = 45)
    )

    private fun buildTestWorkspace(
        capturedCalls: MutableList<Pair<String, JSONObject>> = CopyOnWriteArrayList()
    ): Triple<SalonViewModel, ScreenState, MutableList<Pair<String, JSONObject>>> {
        val fakeWorkspace = object : SalonWorkspace {
            override val configured = true
            override suspend fun currentSession() = Session("access", "refresh", "u1", Long.MAX_VALUE)
            override suspend fun authenticate(mode: String, email: String, password: String, name: String, code: String) = true
            override suspend fun logout() {}
            override suspend fun view(section: String, input: JSONObject): JSONObject {
                capturedCalls.add(section to JSONObject(input.toString()))
                if (section != "people") return obj()
                val srch = input.str("search").trim().lowercase()
                val tier = input.str("tier").trim().uppercase().takeIf { it.isNotEmpty() }
                val inactive = input.str("inactive_days").trim().toIntOrNull()
                val matched = seedCustomers.filter { c ->
                    val matchesSearch = srch.isEmpty() ||
                        c.name.lowercase().contains(srch) ||
                        c.phone.lowercase().contains(srch) ||
                        c.email.lowercase().contains(srch) ||
                        c.id.lowercase() == srch
                    val matchesTier = tier == null || c.tier == tier
                    val matchesInactive = inactive == null || c.inactiveDays >= inactive
                    matchesSearch && matchesTier && matchesInactive
                }
                val rows = JSONArray()
                matched.forEach { c ->
                    rows.put(
                        obj(
                            "id" to c.id,
                            "display_name" to c.name,
                            "phone" to c.phone,
                            "email" to c.email,
                            "tier" to c.tier,
                            "total_visits" to 2,
                            "total_spending" to "3500",
                            "points" to 100
                        )
                    )
                }
                return obj("customers" to rows)
            }
            override suspend fun command(action: String, input: JSONObject) = obj("id" to "c-new")
            override suspend fun imageUrl(path: String) = ""
            override suspend fun upload(path: String, bytes: ByteArray, mime: String) {}
        }
        val fakeGateway = object : BookingGateway {
            override suspend fun openings(request: AppointmentRequest) = emptyList<Instant>()
            override suspend fun price(request: AppointmentRequest) = AppointmentQuote(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "REGULAR"
            )
            override suspend fun reserve(request: AppointmentRequest, expected: BigDecimal) = ""
            override suspend fun reschedule(request: AppointmentRequest) = ""
        }
        val fakeSignal = object : ChangeSignal { override fun changes() = emptyFlow<Unit>() }
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val vm = SalonViewModel(fakeWorkspace, Appointments(fakeGateway), fakeSignal, appContext)
        val identity = obj(
            "profile" to obj("id" to "profile-owner-1", "full_name" to "Owner"),
            "branch" to obj("id" to "branch-1", "timezone" to "Asia/Dhaka", "currency" to "BDT"),
            "staff" to obj("id" to "emp-1", "name" to "Owner", "employee_code" to "LT-1"),
            "permissions" to JSONArray(listOf("crm.manage", "schedule.manage"))
        )
        return Triple(vm, ScreenState(gate = Gate.READY, identity = identity), capturedCalls)
    }

    private fun mountRealPeople(vm: SalonViewModel, screenState: ScreenState) {
        compose.setContent {
            CompositionLocalProvider(LocalModel provides vm, LocalScreen provides screenState) {
                SalonTheme(darkTheme = true) {
                    val nav = rememberNavController()
                    Scaffold { padding ->
                        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            NavHost(
                                navController = nav,
                                startDestination = "people",
                                modifier = Modifier.widthIn(max = 800.dp).fillMaxWidth()
                            ) {
                                composable("people") {
                                    Column(
                                        Modifier
                                            .fillMaxSize()
                                            .imePadding()
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = 20.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(11.dp)
                                    ) {
                                        People(go = {})
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun verifySearchFlow(darkTheme: Boolean) {
        val customers = listOf("Imran Sarkar", "Tariq Hasan")
        compose.setContent {
            SalonTheme(darkTheme = darkTheme) {
                var query by remember { mutableStateOf("") }
                var search by remember { mutableStateOf("") }
                LaunchedEffect(query) {
                    val trimmed = query.trim()
                    if (trimmed == search) return@LaunchedEffect
                    delay(280)
                    search = trimmed
                }
                Column {
                    SalonSearchField(
                        value = query,
                        onValueChange = { query = it },
                        label = "Search customers",
                        placeholder = "Name, phone, email or ID",
                        onSearch = { search = query.trim() },
                        onClear = {
                            query = ""
                            search = ""
                        }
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
    fun salonViewModelCacheIsolatesPeoplePayloadsAndCanonicalKeys() = runBlocking {
        val (vm, _, captured) = buildTestWorkspace()

        // Canonical JSON key ordering is order-independent
        val a = obj("tier" to "PREMIUM", "page" to 0, "search" to "nadia")
        val b = obj("search" to "nadia", "page" to 0, "tier" to "PREMIUM")
        assertEquals(canonicalJson(a), canonicalJson(b))
        assertEquals(vm.cacheKey("people", a), vm.cacheKey("people", b))

        val allInput = peopleQueryJson(SalonRules.peopleFilter("", 0, "", ""))
        val regInput = peopleQueryJson(SalonRules.peopleFilter("", 0, "REGULAR", ""))
        val premInput = peopleQueryJson(SalonRules.peopleFilter("", 0, "PREMIUM", ""))
        val eliteInput = peopleQueryJson(SalonRules.peopleFilter("", 0, "ELITE", ""))
        val inactiveInput = peopleQueryJson(SalonRules.peopleFilter("", 0, "", "30"))
        val searchInput = peopleQueryJson(SalonRules.peopleFilter("imran", 0, "", ""))

        val keys = setOf(allInput, regInput, premInput, eliteInput, inactiveInput, searchInput)
            .map { vm.cacheKey("people", it) }
            .toSet()
        assertEquals(6, keys.size)

        val allRes = vm.read("people", allInput)
        val regRes = vm.read("people", regInput)
        val premRes = vm.read("people", premInput)
        val eliteRes = vm.read("people", eliteInput)
        val inactiveRes = vm.read("people", inactiveInput)
        val searchRes = vm.read("people", searchInput)

        assertEquals(3, allRes.rows("customers").size)
        assertEquals(listOf("Imran Sarkar"), regRes.rows("customers").map { it.str("display_name") })
        assertEquals(listOf("Nadia Rahman"), premRes.rows("customers").map { it.str("display_name") })
        assertEquals(listOf("Farhan Kabir"), eliteRes.rows("customers").map { it.str("display_name") })
        assertEquals(listOf("Farhan Kabir"), inactiveRes.rows("customers").map { it.str("display_name") })
        assertEquals(listOf("Imran Sarkar"), searchRes.rows("customers").map { it.str("display_name") })

        assertEquals(6, captured.size)
        assertFalse(captured[0].second.has("tier"))
        assertEquals("REGULAR", captured[1].second.str("tier"))
        assertEquals("PREMIUM", captured[2].second.str("tier"))
        assertEquals("ELITE", captured[3].second.str("tier"))
        assertEquals("30", captured[4].second.str("inactive_days"))
        assertEquals("imran", captured[5].second.str("search"))
    }

    @Test
    fun realPeopleScreenSearchUpdatesVisibleTextShowsClearAndDispatchesSearchPayload() {
        val (vm, screenState, captured) = buildTestWorkspace()
        mountRealPeople(vm, screenState)

        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isNotEmpty()
        }
        // Verifies EditAction("Add New Customer") renders its button and did not hijack trailing lambda
        compose.onNodeWithText("Add New Customer").assertIsDisplayed()
        compose.onNodeWithText("Nadia Rahman").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Farhan Kabir").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()

        compose.onNodeWithText("Search customers").performScrollTo().performClick()
        compose.onNodeWithText("Search customers").performTextInput("Imran")

        compose.onNodeWithText("Imran").assertIsDisplayed()
        compose.onNodeWithContentDescription("Clear search").assertIsDisplayed()

        compose.waitUntil(timeoutMillis = 3_000) {
            captured.any { it.first == "people" && it.second.str("search") == "Imran" } &&
                compose.onAllNodes(hasText("Nadia Rahman")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Imran Sarkar").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Search customers").performScrollTo()
        compose.onNodeWithText("Imran").assertIsDisplayed()
        val searchPayload = captured.last { it.first == "people" && it.second.str("search") == "Imran" }.second
        assertEquals(0, searchPayload.optInt("page"))
        assertFalse(searchPayload.has("tier"))

        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Nadia Rahman")).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasText("Farhan Kabir")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Farhan Kabir").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun realPeopleScreenTierAndActivityFiltersDispatchPayloadsAndFilterRenderedCustomers() {
        val (vm, screenState, captured) = buildTestWorkspace()
        mountRealPeople(vm, screenState)

        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Tier · All Tiers").assertIsDisplayed()
        compose.onNodeWithText("Activity · All Customers").assertIsDisplayed()

        // Tier -> Premium
        compose.onNodeWithText("Tier · All Tiers").performClick()
        compose.onNodeWithText("Premium").performClick()
        compose.onNodeWithText("Tier · Premium").assertIsDisplayed()
        compose.onNodeWithText("Filtering: Premium").assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 3_000) {
            captured.any { it.first == "people" && it.second.str("tier") == "PREMIUM" } &&
                compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodes(hasText("Farhan Kabir")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Nadia Rahman").assertIsDisplayed()

        // Tier -> Elite
        compose.onNodeWithText("Tier · Premium").performClick()
        compose.onNodeWithText("Elite").performClick()
        compose.onNodeWithText("Tier · Elite").assertIsDisplayed()
        compose.onNodeWithText("Filtering: Elite").assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 3_000) {
            captured.any { it.first == "people" && it.second.str("tier") == "ELITE" } &&
                compose.onAllNodes(hasText("Nadia Rahman")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Farhan Kabir").assertIsDisplayed()

        // Tier -> Regular
        compose.onNodeWithText("Tier · Elite").performClick()
        compose.onNodeWithText("Regular").performClick()
        compose.onNodeWithText("Tier · Regular").assertIsDisplayed()
        compose.onNodeWithText("Filtering: Regular").assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 3_000) {
            captured.any { it.first == "people" && it.second.str("tier") == "REGULAR" } &&
                compose.onAllNodes(hasText("Farhan Kabir")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Imran Sarkar").assertIsDisplayed()

        // Activity -> Inactive 30 d (Regular + Inactive 30 d matches 0 customers -> empty state + Reset filters)
        compose.onNodeWithText("Activity · All Customers").performClick()
        compose.onNodeWithText("Inactive 30 d").performClick()
        compose.onNodeWithText("Activity · Inactive 30 d").assertIsDisplayed()
        compose.onNodeWithText("Filtering: Regular · Inactive 30 d").assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 3_000) {
            captured.any {
                it.first == "people" &&
                    it.second.str("tier") == "REGULAR" &&
                    it.second.str("inactive_days") == "30"
            } && compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("No Regular customer profiles match the current filters.").assertIsDisplayed()

        // Reset filters restores All Tiers + All Customers and all 3 customers
        compose.onAllNodes(hasText("Reset filters"))[0].performClick()
        compose.onNodeWithText("Tier · All Tiers").assertIsDisplayed()
        compose.onNodeWithText("Activity · All Customers").assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasText("Nadia Rahman")).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasText("Farhan Kabir")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun realPeopleScreenRetainsRealSoftKeyboardTypingWithoutReset() {
        val (vm, screenState, captured) = buildTestWorkspace()
        mountRealPeople(vm, screenState)

        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Search customers").performClick()
        compose.waitForIdle()

        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val dm = compose.activity.resources.displayMetrics
        val y = (dm.heightPixels * 0.80f).toInt()
        Thread.sleep(900)
        for (xFrac in listOf(0.35f, 0.50f, 0.65f)) {
            val x = (dm.widthPixels * xFrac).toInt()
            ui.executeShellCommand("input tap $x $y").close()
            Thread.sleep(250)
        }
        Thread.sleep(500)
        compose.waitForIdle()

        val node = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().first()
        val typed = node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        assertNotEquals("Soft keyboard input must not be cleared on recomposition", "", typed)
        assertTrue("Expected at least 1 typed character, got '$typed'", typed.isNotEmpty())
        compose.onNodeWithContentDescription("Clear search").assertIsDisplayed()
        compose.waitUntil(timeoutMillis = 3_000) {
            captured.any { it.first == "people" && it.second.str("search") == typed.trim() }
        }
    }
}
