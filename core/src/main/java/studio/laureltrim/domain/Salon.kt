package studio.laureltrim.domain

import java.math.RoundingMode
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Session(val access: String, val refresh: String, val userId: String, val expires: Long) {
    fun needsRefresh(seconds: Long) = expires <= seconds + 60
}

data class BookingSelection(val serviceId: String, val stylistId: String?, val date: LocalDate, val start: Instant?) {
    fun withDate(value: LocalDate) = copy(date = value, start = null)
    fun withStylist(value: String?) = copy(stylistId = value, start = null)
}

object SalonRules {
    fun validServer(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null
    }.getOrDefault(false)

    fun checkoutLink(value: String): Boolean = validServer(value) && URI(value).run {
        host in setOf("sandbox.sslcommerz.com", "securepay.sslcommerz.com") && port in setOf(-1, 443)
    }

    fun money(value: String, currency: String): String {
        val amount = value.toBigDecimalOrNull() ?: return "—"
        return currency + " " + amount.setScale(2, RoundingMode.HALF_UP).toPlainString()
    }

    fun label(value: String) = value.replace('_', ' ').lowercase(Locale.ROOT)
        .replaceFirstChar { it.titlecase(Locale.ROOT) }

    fun time(value: String, zone: ZoneId, pattern: String = "EEE, d MMM · HH:mm"): String =
        runCatching { DateTimeFormatter.ofPattern(pattern).withZone(zone).format(Instant.parse(value)) }.getOrElse { value }

    fun validPhone(value: String): Boolean {
        val trimmed = value.trim()
        return Regex("^\\+?[0-9]{7,15}$").matches(trimmed)
    }

    fun validEmail(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return true
        return Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(trimmed)
    }

    fun visitTransitions(status: String, desk: Boolean, assigned: Boolean, customer: Boolean, future: Boolean): List<String> =
        when (status) {
            "pending" -> if (desk) listOf("confirmed", "cancelled") else if (customer && future) listOf("cancelled") else emptyList()
            "confirmed" -> when {
                desk -> listOf("checked_in", "cancelled", "no_show")
                customer && future -> listOf("cancelled")
                else -> emptyList()
            }
            "checked_in" -> if (desk || assigned) listOf("in_progress") else emptyList()
            "in_progress" -> if (desk || assigned) listOf("completed") else emptyList()
            else -> emptyList()
        }
}
