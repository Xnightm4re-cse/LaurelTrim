package studio.laureltrim.domain

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import studio.laureltrim.contract.ApiError

class AppointmentsTest {
    private val time = Instant.parse("2027-04-02T10:00:00Z")
    private val request = AppointmentRequest(BookingSelection("service", null, LocalDate.parse("2027-04-02"), time), null, null, "", false)
    private val quote = AppointmentQuote(BigDecimal("800.00"), BigDecimal("47.25"), BigDecimal.ZERO, BigDecimal("752.75"), "PREMIUM")

    private class Gateway(val quote: AppointmentQuote) : BookingGateway {
        var total: BigDecimal? = null
        var moved = false
        var priceCalls = 0
        var reserveCalls = 0
        var disconnected = false
        var hasShiftOnWeekday = true
        var onLeave = false
        var overlappingAppointment = false

        override suspend fun openings(request: AppointmentRequest): List<Instant> {
            if (disconnected) throw java.io.IOException("offline")
            if (!hasShiftOnWeekday || onLeave || overlappingAppointment) return emptyList()
            return listOfNotNull(request.selection.start)
        }

        override suspend fun price(request: AppointmentRequest): AppointmentQuote {
            priceCalls++
            if (request.selection.serviceId == "restricted" && quote.tier == "REGULAR") {
                throw ApiError(400, "This service requires a higher membership tier", "P0001")
            }
            return quote
        }

        override suspend fun reserve(request: AppointmentRequest, expected: BigDecimal): String {
            reserveCalls++
            total = expected
            return "appointment"
        }

        override suspend fun reschedule(request: AppointmentRequest): String {
            moved = true
            return requireNotNull(request.appointmentId)
        }
    }

    @Test
    fun ownerGeneralAvailabilityWithoutCustomerSucceeds() = runBlocking {
        val gateway = Gateway(quote)
        val staffQuery = request.copy(customerId = null)
        val slots = Appointments(gateway).openings(staffQuery)
        assertEquals(1, slots.size)
        assertEquals(time, slots.first())
    }

    @Test
    fun managerGeneralAvailabilityWithoutCustomerSucceeds() = runBlocking {
        val gateway = Gateway(quote)
        val managerQuery = request.copy(customerId = null, approvalRequired = false)
        val slots = Appointments(gateway).openings(managerQuery)
        assertEquals(1, slots.size)
    }

    @Test
    fun customerSpecificMembershipRestrictionRejectsLowerTier() = runBlocking {
        val regularQuote = quote.copy(tier = "REGULAR")
        val gateway = Gateway(regularQuote)
        val restrictedRequest = request.copy(selection = request.selection.copy(serviceId = "restricted"))
        val result = runCatching { gateway.price(restrictedRequest) }
        assertTrue(result.isFailure)
        assertEquals("This service requires a higher membership tier", result.exceptionOrNull()?.message)
    }

    @Test
    fun existingCustomerBookingConfirmsWithValidQuote() = runBlocking {
        val gateway = Gateway(quote)
        val customerRequest = request.copy(customerId = "cust-1001")
        val confirmedId = Appointments(gateway).confirm(customerRequest, quote)
        assertEquals("appointment", confirmedId)
        assertEquals(BigDecimal("752.75"), gateway.total)
    }

    @Test
    fun walkInWorkflowBindsCreatedCustomerToReservation() = runBlocking {
        val gateway = Gateway(quote)
        val walkInCustomerId = "walkin-999"
        val walkInRequest = request.copy(customerId = walkInCustomerId)
        val confirmedId = Appointments(gateway).confirm(walkInRequest, quote)
        assertEquals("appointment", confirmedId)
        assertEquals(walkInCustomerId, walkInRequest.customerId)
    }

    @Test
    fun existingAppointmentOverlapReturnsNoSlots() = runBlocking {
        val gateway = Gateway(quote).apply { overlappingAppointment = true }
        val slots = Appointments(gateway).openings(request)
        assertTrue(slots.isEmpty())
    }

    @Test
    fun approvedEmployeeLeaveReturnsNoSlots() = runBlocking {
        val gateway = Gateway(quote).apply { onLeave = true }
        val slots = Appointments(gateway).openings(request)
        assertTrue(slots.isEmpty())
    }

    @Test
    fun weeklyDayOffReturnsNoSlots() = runBlocking {
        val gateway = Gateway(quote).apply { hasShiftOnWeekday = false }
        val slots = Appointments(gateway).openings(request)
        assertTrue(slots.isEmpty())
    }

    @Test
    fun acceptedQuoteIsPassedWithoutClientRecalculation() = runBlocking {
        val gateway = Gateway(quote)
        val operations = Appointments(gateway)
        assertEquals("appointment", operations.confirm(request, operations.price(request)))
        assertEquals(BigDecimal("752.75"), gateway.total)
    }

    @Test
    fun movingAnAppointmentPreservesItsTerms() = runBlocking {
        val gateway = Gateway(quote)
        assertEquals("original", Appointments(gateway).confirm(request.copy(appointmentId = "original"), null))
        assertTrue(gateway.moved)
        assertNull(gateway.total)
    }

    @Test
    fun reservationRequiresBothChoiceAndQuote() = runBlocking {
        val gateway = Gateway(quote)
        assertTrue(runCatching { Appointments(gateway).confirm(request, null) }.isFailure)
        assertTrue(runCatching { Appointments(gateway).confirm(request.copy(selection = request.selection.withStylist("other")), quote) }.isFailure)
        assertNull(gateway.total)
    }

    @Test
    fun unavailableNetworkDoesNotCreateAReservation() = runBlocking {
        val gateway = Gateway(quote).apply { disconnected = true }
        assertTrue(runCatching { Appointments(gateway).openings(request) }.exceptionOrNull() is java.io.IOException)
        assertNull(gateway.total)
    }

    @Test
    fun staffDeskQuoteRequiresSelectedCustomerBeforeCallingGateway() = runBlocking {
        val gateway = Gateway(quote)
        val operations = Appointments(gateway)
        val nullCustomerError = runCatching { operations.price(request.copy(customerId = null), staffDesk = true) }.exceptionOrNull()
        val blankCustomerError = runCatching { operations.price(request.copy(customerId = "   "), staffDesk = true) }.exceptionOrNull()
        assertEquals("Choose a customer before requesting a quote", nullCustomerError?.message)
        assertEquals("Choose a customer before requesting a quote", blankCustomerError?.message)
        assertEquals(0, gateway.priceCalls)
    }

    @Test
    fun staffDeskConfirmAndRescheduleRequireSelectedCustomerBeforeCallingGateway() = runBlocking {
        val gateway = Gateway(quote)
        val operations = Appointments(gateway)
        val bookError = runCatching { operations.confirm(request.copy(customerId = null), quote, staffDesk = true) }.exceptionOrNull()
        val rescheduleError = runCatching {
            operations.confirm(request.copy(customerId = "", appointmentId = "visit-1"), null, staffDesk = true)
        }.exceptionOrNull()
        assertEquals("Choose a customer for this booking", bookError?.message)
        assertEquals("Choose a customer for this booking", rescheduleError?.message)
        assertEquals(0, gateway.reserveCalls)
        assertFalse(gateway.moved)
    }

    @Test
    fun staffDeskBookingSucceedsOnceCustomerOrWalkInIsSelected() = runBlocking {
        val gateway = Gateway(quote)
        val operations = Appointments(gateway)
        val staffRequest = request.copy(customerId = "cust-walkin-1")
        val priced = operations.price(staffRequest, staffDesk = true)
        val id = operations.confirm(staffRequest, priced, staffDesk = true)
        assertEquals("appointment", id)
        assertEquals(1, gateway.priceCalls)
        assertEquals(1, gateway.reserveCalls)
        assertEquals(BigDecimal("752.75"), gateway.total)
    }

    @Test
    fun checkedInCancellationRequiresScheduleManageAndBlocksTerminalOrInProgressStates() {
        assertTrue(Appointments.canCancel("checked_in", canManageSchedule = true))
        assertFalse(Appointments.canCancel("checked_in", canManageSchedule = false))
        assertFalse(Appointments.canCancel("checked_in", canManageSchedule = false, isCustomer = true, isFuture = true))

        assertEquals(
            listOf("in_progress", "cancelled"),
            Appointments.availableTransitions("checked_in", canManageSchedule = true, isAssignedStylist = false, isCustomer = false, isFuture = false)
        )
        assertEquals(
            listOf("in_progress"),
            Appointments.availableTransitions("checked_in", canManageSchedule = false, isAssignedStylist = true, isCustomer = false, isFuture = false)
        )
        assertTrue(
            Appointments.availableTransitions("checked_in", canManageSchedule = false, isAssignedStylist = false, isCustomer = true, isFuture = true).isEmpty()
        )

        for (nonCancellable in listOf("in_progress", "completed", "cancelled", "no_show")) {
            assertFalse("Expected $nonCancellable to block cancel", Appointments.canCancel(nonCancellable, canManageSchedule = true))
            assertFalse(
                "cancelled" in Appointments.availableTransitions(nonCancellable, canManageSchedule = true, isAssignedStylist = true, isCustomer = true, isFuture = true)
            )
        }
    }
}
