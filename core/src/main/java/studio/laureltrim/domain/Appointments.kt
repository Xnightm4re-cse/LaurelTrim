package studio.laureltrim.domain

import java.math.BigDecimal
import java.time.Instant

data class AppointmentRequest(
    val selection: BookingSelection,
    val customerId: String?,
    val appointmentId: String?,
    val promotion: String,
    val approvalRequired: Boolean
)

data class AppointmentQuote(
    val listPrice: BigDecimal,
    val membershipDiscount: BigDecimal,
    val promotionDiscount: BigDecimal,
    val total: BigDecimal,
    val tier: String
)

interface BookingGateway {
    suspend fun openings(request: AppointmentRequest): List<Instant>
    suspend fun price(request: AppointmentRequest): AppointmentQuote
    suspend fun reserve(request: AppointmentRequest, expected: BigDecimal): String
    suspend fun reschedule(request: AppointmentRequest): String
}

class Appointments(private val gateway: BookingGateway) {
    suspend fun openings(request: AppointmentRequest) = gateway.openings(request)

    suspend fun price(request: AppointmentRequest, staffDesk: Boolean = false): AppointmentQuote {
        if (staffDesk) require(!request.customerId.isNullOrBlank()) { "Choose a customer before requesting a quote" }
        return gateway.price(request)
    }

    suspend fun confirm(request: AppointmentRequest, quote: AppointmentQuote?, staffDesk: Boolean = false): String {
        require(request.selection.start != null) { "Choose an available time" }
        if (staffDesk) require(!request.customerId.isNullOrBlank()) { "Choose a customer for this booking" }
        if (request.appointmentId != null) return gateway.reschedule(request)
        val total = requireNotNull(quote) { "Review the booking price first" }.total
        require(total.signum() >= 0) { "Invalid quoted price" }
        return gateway.reserve(request, total)
    }
}
