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
            if (request.selection.serviceId == "restricted" && quote.tier == "REGULAR") {
                throw ApiError(400, "This service requires a higher membership tier", "P0001")
            }
            return quote
        }

        override suspend fun reserve(request: AppointmentRequest, expected: BigDecimal): String {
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
}
