package studio.laureltrim.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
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
        val normalized = value.trim().replace(Regex("[\\s\\-()]+"), "")
        return Regex("^\\+?[0-9]{7,15}$").matches(normalized)
    }

    fun validEmail(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return true
        return Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$").matches(trimmed)
    }

    fun fieldError(type: String, value: String, required: Boolean): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        return when (type) {
            "phone" -> if (validPhone(trimmed)) null else "Enter a valid phone number (7–15 digits, optional leading +)."
            "email" -> if (validEmail(trimmed)) null else "Enter a valid email address (e.g. name@example.com)."
            "number" -> if (trimmed.toBigDecimalOrNull() != null) null else "Enter a valid number."
            "time" -> if (runCatching { LocalTime.parse(trimmed) }.isSuccess) null else "Choose a valid time (HH:mm)."
            else -> null
        }
    }

    fun validShiftWindow(opens: String, closes: String): Boolean = runCatching {
        LocalTime.parse(opens.trim()).isBefore(LocalTime.parse(closes.trim()))
    }.getOrDefault(false)

    fun formatShiftTime(value: String): String = runCatching {
        DateTimeFormatter.ofPattern("HH:mm").format(LocalTime.parse(value.trim()))
    }.getOrElse { value.take(5) }

    fun stockDelta(kind: String, rawQuantity: String, decrease: Boolean = false): BigDecimal? {
        val parsed = rawQuantity.trim().toBigDecimalOrNull() ?: return null
        if (parsed.signum() == 0) return null
        return when (kind) {
            "purchase" -> if (parsed.signum() > 0) parsed else null
            "usage" -> parsed.abs().negate()
            "adjustment" -> if (decrease) parsed.abs().negate() else parsed
            else -> null
        }
    }

    fun compensationSummary(salary: String, commissionPct: String, currency: String): String? {
        val cleanSalary = salary.trim()
        val cleanCommission = commissionPct.trim()
        if (cleanSalary.isEmpty() && cleanCommission.isEmpty()) return null
        val parts = buildList {
            if (cleanSalary.isNotEmpty()) add("Salary · " + money(cleanSalary, currency))
            if (cleanCommission.isNotEmpty()) add("$cleanCommission% commission")
        }
        return parts.joinToString(" · ")
    }

    fun payrollEmployeeLabel(displayName: String, employeeCode: String, active: Boolean = true): String {
        val base = listOf(displayName.trim(), employeeCode.trim()).filter(String::isNotEmpty).joinToString(" · ")
        return if (active) base else "$base (Inactive)"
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
