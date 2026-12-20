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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.emptyFlow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import studio.laureltrim.contract.ChangeSignal
import studio.laureltrim.contract.SalonWorkspace
import studio.laureltrim.contract.obj
import studio.laureltrim.contract.strings
import studio.laureltrim.domain.AppointmentQuote
import studio.laureltrim.domain.AppointmentRequest
import studio.laureltrim.domain.Appointments
import studio.laureltrim.domain.BookingGateway
import studio.laureltrim.domain.Session

class OwnerDeleteTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private data class CustomerRow(
        val id: String,
        val name: String,
        val phone: String,
        val tier: String,
        val visits: Int
    )

    private data class StaffRow(
        val id: String,
        val code: String,
        val name: String,
        val role: String,
        val designation: String
    )

    private class FakeSalonHarness(
        private val roleCode: String,
        private val currentStaffId: String = "emp-owner"
    ) {
        val customers = CopyOnWriteArrayList(
            listOf(
                CustomerRow("c-reg", "Imran Sarkar", "+8801711000001", "REGULAR", 2),
                CustomerRow("c-prem", "Nadia Rahman", "+8801711000002", "PREMIUM", 5),
                CustomerRow("c-elite", "Farhan Kabir", "+8801711000003", "ELITE", 9)
            )
        )
        val employees = CopyOnWriteArrayList(
            listOf(
                StaffRow("emp-owner", "LT-1", "Ahsan Owner", "owner", "Founder"),
                StaffRow("emp-mgr", "LT-2", "Tariq Manager", "manager", "Floor Manager"),
                StaffRow("emp-barber", "LT-3", "Sajib Barber", "barber", "Master Barber"),
                StaffRow("emp-rec", "LT-4", "Mina Desk", "receptionist", "Front Desk")
            )
        )
        val commands = CopyOnWriteArrayList<Pair<String, JSONObject>>()

        private fun identityPayload(): JSONObject {
            val perms = buildList {
                add("crm.manage")
                add("schedule.manage")
                add("staff.manage")
                add("attendance.manage")
                if (roleCode == "owner") add("roles.manage")
            }
            return obj(
                "profile" to obj("id" to "prof-$roleCode", "full_name" to if (roleCode == "owner") "Ahsan Owner" else "Tariq Manager"),
                "branch" to obj("id" to "b1", "timezone" to "Asia/Dhaka", "currency" to "BDT"),
                "staff" to obj("id" to currentStaffId, "employee_code" to if (roleCode == "owner") "LT-1" else "LT-2"),
                "permissions" to JSONArray(perms),
                "roles" to JSONArray(listOf(obj("code" to roleCode, "title" to roleCode.replaceFirstChar { it.uppercase() })))
            )
        }

        val workspace: SalonWorkspace = object : SalonWorkspace {
            override val configured = true
            override suspend fun currentSession() = Session("access", "refresh", "prof-$roleCode", Long.MAX_VALUE)
            override suspend fun authenticate(mode: String, email: String, password: String, name: String, code: String) = true
            override suspend fun logout() {}
            override suspend fun view(section: String, input: JSONObject): JSONObject = when (section) {
                "identity" -> identityPayload()
                "people" -> obj(
                    "customers" to JSONArray(
                        customers.map { c ->
                            obj(
                                "id" to c.id,
                                "display_name" to c.name,
                                "phone" to c.phone,
                                "tier" to c.tier,
                                "total_visits" to c.visits,
                                "total_spending" to (c.visits * 500).toString(),
                                "points" to (c.visits * 10)
                            )
                        }
                    )
                )
                "team" -> obj(
                    "employees" to JSONArray(
                        employees.map { e ->
                            obj(
                                "id" to e.id,
                                "employee_code" to e.code,
                                "display_name" to e.name,
                                "role" to e.role,
                                "designation" to e.designation,
                                "active" to true,
                                "joined" to "2026-01-01",
                                "skills" to JSONArray()
                            )
                        }
                    ),
                    "roles" to JSONArray(
                        listOf(
                            obj("code" to "owner", "title" to "Owner", "privileged" to true),
                            obj("code" to "manager", "title" to "Manager", "privileged" to true),
                            obj("code" to "barber", "title" to "Barber", "privileged" to false),
                            obj("code" to "receptionist", "title" to "Receptionist", "privileged" to false)
                        )
                    ),
                    "permissions" to JSONArray()
                )
                "shift" -> obj("schedules" to JSONArray(), "attendance" to JSONArray(), "leave" to JSONArray())
                else -> obj()
            }

            override suspend fun command(action: String, input: JSONObject): JSONObject {
                commands.add(action to JSONObject(input.toString()))
                when (action) {
                    "customers_delete" -> {
                        val ids = input.strings("customer_ids").toSet()
                        val removed = customers.filter { it.id in ids }
                        customers.removeAll(removed.toSet())
                        return obj("deleted_count" to removed.size, "deleted_ids" to JSONArray(removed.map { it.id }))
                    }
                    "staff_delete" -> {
                        val ids = input.strings("employee_ids").toSet()
                        val removed = employees.filter { it.id in ids }
                        employees.removeAll(removed.toSet())
                        return obj("deleted_count" to removed.size, "deleted_ids" to JSONArray(removed.map { it.id }))
                    }
                }
                return obj()
            }

            override suspend fun imageUrl(path: String) = ""
            override suspend fun upload(path: String, bytes: ByteArray, mime: String) {}
        }

        fun createViewModel(): SalonViewModel {
            val gateway = object : BookingGateway {
                override suspend fun openings(request: AppointmentRequest) = emptyList<Instant>()
                override suspend fun price(request: AppointmentRequest) = AppointmentQuote(
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "REGULAR"
                )
                override suspend fun reserve(request: AppointmentRequest, expected: BigDecimal) = ""
                override suspend fun reschedule(request: AppointmentRequest) = ""
            }
            val updates = object : ChangeSignal { override fun changes() = emptyFlow<Unit>() }
            val vm = SalonViewModel(
                repository = workspace,
                appointments = Appointments(gateway),
                updates = updates,
                context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            )
            vm.start(staff = true)
            return vm
        }
    }

    private fun mountScreen(
        vm: SalonViewModel,
        dark: Boolean,
        content: @androidx.compose.runtime.Composable () -> Unit
    ) {
        compose.setContent {
            val state by vm.state.collectAsState()
            SalonTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalModel provides vm, LocalScreen provides state) {
                    Scaffold { padding ->
                        if (state.gate == Gate.READY) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .padding(padding)
                                    .imePadding(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Column(
                                    Modifier
                                        .widthIn(max = 840.dp)
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    content()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun nonOwnerManagerSeesNoDeleteOrSelectControlsInPeopleAndTeam() {
        val harness = FakeSalonHarness(roleCode = "manager", currentStaffId = "emp-mgr")
        val vm = harness.createViewModel()
        mountScreen(vm, dark = true) {
            People(go = {})
            Team()
        }

        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasText("Sajib Barber")).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Select").assertDoesNotExist()
        compose.onNodeWithText("Delete Customer").assertDoesNotExist()

        compose.onNodeWithText("Sajib Barber").performScrollTo().performClick()
        compose.onNodeWithText("Actions").performScrollTo().performClick()
        compose.onNodeWithText("Delete Staff Account").assertDoesNotExist()
    }

    @Test
    fun ownerSingleAndBatchCustomerDeleteDispatchesPayloadsAndUpdatesList() {
        val harness = FakeSalonHarness(roleCode = "owner", currentStaffId = "emp-owner")
        val vm = harness.createViewModel()
        mountScreen(vm, dark = true) {
            People(go = {})
        }

        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isNotEmpty()
        }

        // Individual delete on first customer (Imran Sarkar)
        compose.onAllNodes(hasText("Delete Customer"))[0].performScrollTo().performClick()
        compose.onNodeWithText("Delete Imran Sarkar?").assertIsDisplayed()
        compose.onNodeWithText("Phone: +8801711000001", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Completed visits: 2", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Delete permanently").performClick()

        compose.waitUntil(timeoutMillis = 3_000) {
            harness.commands.any { it.first == "customers_delete" } &&
                compose.onAllNodes(hasText("Imran Sarkar")).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(listOf("c-reg"), harness.commands[0].second.strings("customer_ids"))

        // Batch selective delete on remaining two customers
        compose.onNodeWithText("Select").performScrollTo().performClick()
        compose.onNodeWithText("0 selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Select Nadia Rahman").performScrollTo().performClick()
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Select visible").performScrollTo().performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithText("Delete Selected (2)").performScrollTo().performClick()

        compose.onNodeWithText("Delete 2 selected customers?").assertIsDisplayed()
        compose.onNodeWithText("Nadia Rahman, Farhan Kabir", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Delete 2 customers").performClick()

        compose.waitUntil(timeoutMillis = 3_000) {
            harness.commands.size == 2 &&
                compose.onAllNodes(hasText("Nadia Rahman")).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodes(hasText("Farhan Kabir")).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(setOf("c-prem", "c-elite"), harness.commands[1].second.strings("customer_ids").toSet())
        compose.onNodeWithText("Select").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun ownerSingleAndBatchStaffDeleteProtectsOwnerAndSelfAndUpdatesTeam() {
        val harness = FakeSalonHarness(roleCode = "owner", currentStaffId = "emp-owner")
        val vm = harness.createViewModel()
        mountScreen(vm, dark = false) {
            Team()
        }

        compose.waitUntil(timeoutMillis = 3_000) {
            compose.onAllNodes(hasText("Ahsan Owner")).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodes(hasText("Sajib Barber")).fetchSemanticsNodes().isNotEmpty()
        }

        // Owner LT-1 must never show Delete Staff Account
        compose.onNodeWithText("Ahsan Owner").performScrollTo().performClick()
        compose.onNodeWithText("Actions").performScrollTo().performClick()
        compose.onNodeWithText("Delete Staff Account").assertDoesNotExist()
        compose.onNodeWithText("Ahsan Owner").performScrollTo().performClick() // collapse

        // Individual delete on Barber LT-3
        compose.onNodeWithText("Sajib Barber").performScrollTo().performClick()
        compose.onNodeWithText("Actions").performScrollTo().performClick()
        compose.onNodeWithText("Delete Staff Account").performScrollTo().performClick()
        compose.onNodeWithText("Delete Sajib Barber (LT-3)?").assertIsDisplayed()
        compose.onNodeWithText("Role: Barber", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Delete staff account").performClick()

        compose.waitUntil(timeoutMillis = 3_000) {
            harness.commands.any { it.first == "staff_delete" } &&
                compose.onAllNodes(hasText("Sajib Barber")).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(listOf("emp-barber"), harness.commands[0].second.strings("employee_ids"))

        // Batch selective delete on remaining eligible staff (Manager + Receptionist), Owner Protected
        compose.onNodeWithText("Select").performScrollTo().performClick()
        compose.onNodeWithText("Protected").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Select Ahsan Owner").assertDoesNotExist()

        compose.onNodeWithText("Select eligible").performScrollTo().performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithText("Delete Selected (2)").performScrollTo().performClick()

        compose.onNodeWithText("Delete 2 selected staff accounts?").assertIsDisplayed()
        compose.onNodeWithText("Tariq Manager (LT-2)", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Mina Desk (LT-4)", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Delete 2 accounts").performClick()

        compose.waitUntil(timeoutMillis = 3_000) {
            harness.commands.size == 2 &&
                compose.onAllNodes(hasText("Tariq Manager")).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodes(hasText("Mina Desk")).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(setOf("emp-mgr", "emp-rec"), harness.commands[1].second.strings("employee_ids").toSet())
        assertTrue(compose.onAllNodes(hasText("Ahsan Owner")).fetchSemanticsNodes().isNotEmpty())
    }
}
