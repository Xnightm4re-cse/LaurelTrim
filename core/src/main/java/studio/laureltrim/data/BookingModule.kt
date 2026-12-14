package studio.laureltrim.data

import studio.laureltrim.contract.*

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.math.BigDecimal
import java.time.Instant
import studio.laureltrim.domain.*

private class SupabaseBookings(private val repository: SalonRepository) : BookingGateway {
    private fun AppointmentRequest.payload() = obj(
        "service_id" to selection.serviceId, "employee_id" to selection.stylistId,
        "date" to selection.date.toString(), "starts_at" to selection.start?.toString(),
        "customer_id" to customerId, "appointment_id" to appointmentId,
        "promo" to promotion, "pending" to approvalRequired
    )

    override suspend fun openings(request: AppointmentRequest): List<Instant> =
        repository.slots(request.payload()).map { Instant.parse(it.getString("starts_at")) }

    override suspend fun price(request: AppointmentRequest): AppointmentQuote {
        val data = repository.quote(request.payload())
        return AppointmentQuote(data.getString("list_price").toBigDecimal(), data.getString("membership_discount").toBigDecimal(),
            data.getString("promotion_discount").toBigDecimal(), data.getString("total").toBigDecimal(), data.getString("tier"))
    }

    override suspend fun reserve(request: AppointmentRequest, expected: BigDecimal): String =
        repository.command("book", request.payload().put("expected_total", expected.toPlainString())).getString("id")

    override suspend fun reschedule(request: AppointmentRequest): String =
        repository.command("reschedule", request.payload().put("id", request.appointmentId)).getString("id")
}

@Module
@InstallIn(SingletonComponent::class)
object BookingModule {
    @Provides fun workspace(repository: SalonRepository): SalonWorkspace = repository
    @Provides fun changes(updates: LiveUpdates): ChangeSignal = updates
    @Provides fun appointments(repository: SalonRepository): Appointments = Appointments(SupabaseBookings(repository))
}
