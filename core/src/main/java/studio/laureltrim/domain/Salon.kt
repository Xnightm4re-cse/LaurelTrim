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

data class PeopleFilter(
    val search: String = "",
    val page: Int = 0,
    val tier: String? = null,
    val inactiveDays: Int? = null
) {
    fun toQueryParams(): Map<String, Any> = linkedMapOf<String, Any>().apply {
        put("search", search)
        put("page", page)
        if (tier != null) put("tier", tier)
        if (inactiveDays != null) put("inactive_days", inactiveDays.toString())
    }

    fun cacheKey(): String =
        "search=$search|page=$page|tier=${tier.orEmpty()}|inactive_days=${inactiveDays?.toString().orEmpty()}"

    fun matchesTier(customerTier: String?): Boolean {
        val expected = tier ?: return true
        val actual = customerTier?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "REGULAR"
        return actual == expected
    }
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

    const val MIN_PASSWORD_LENGTH = 10
    const val MAX_PASSWORD_LENGTH = 128
    const val MAX_PHOTO_EDGE_PX = 1600
    const val MAX_PHOTO_UPLOAD_BYTES = 4_500_000
    const val DEFAULT_JPEG_QUALITY = 82

    fun unreadBadgeText(count: Int): String? = when {
        count <= 0 -> null
        count > 99 -> "99+"
        else -> count.toString()
    }

    fun passwordError(password: String, confirm: String = ""): String? = when {
        password.isEmpty() -> null
        password.length < MIN_PASSWORD_LENGTH -> "Password must be at least $MIN_PASSWORD_LENGTH characters."
        password.length > MAX_PASSWORD_LENGTH -> "Password must be at most $MAX_PASSWORD_LENGTH characters."
        confirm.isNotEmpty() && password != confirm -> "Passwords do not match."
        else -> null
    }

    fun canSubmitPasswordChange(password: String, confirm: String): Boolean =
        password.length in MIN_PASSWORD_LENGTH..MAX_PASSWORD_LENGTH && password == confirm

    fun photoTargetDimensions(width: Int, height: Int, maxEdge: Int = MAX_PHOTO_EDGE_PX): Pair<Int, Int> {
        require(width > 0 && height > 0 && maxEdge > 0) { "Invalid image dimensions" }
        val longest = maxOf(width, height)
        if (longest <= maxEdge) return width to height
        return if (width >= height) {
            maxEdge to maxOf(1, Math.round(height.toDouble() * maxEdge / width).toInt())
        } else {
            maxOf(1, Math.round(width.toDouble() * maxEdge / height).toInt()) to maxEdge
        }
    }

    fun photoSampleSize(width: Int, height: Int, maxEdge: Int = MAX_PHOTO_EDGE_PX): Int {
        require(width > 0 && height > 0 && maxEdge > 0) { "Invalid image dimensions" }
        var sample = 1
        while ((width / (sample * 2)) >= maxEdge || (height / (sample * 2)) >= maxEdge) {
            sample *= 2
        }
        return sample
    }

    fun jpegQualitySteps(initial: Int = DEFAULT_JPEG_QUALITY, step: Int = 10, min: Int = 32): List<Int> {
        require(initial in 1..100 && step > 0 && min in 1..initial)
        return buildList {
            var q = initial
            while (q >= min) {
                add(q)
                q -= step
            }
            if (last() != min) add(min)
        }
    }

    fun peopleFilter(search: String, page: Int, tier: String, inactiveDays: String): PeopleFilter {
        val cleanSearch = search.trim()
        val cleanPage = page.coerceAtLeast(0)
        val cleanTier = tier.trim().uppercase(Locale.ROOT).takeIf { it in setOf("REGULAR", "PREMIUM", "ELITE") }
        val cleanInactiveDays = inactiveDays.trim().toIntOrNull()?.takeIf { it > 0 }
        return PeopleFilter(cleanSearch, cleanPage, cleanTier, cleanInactiveDays)
    }

    fun isDeletableStaff(employeeId: String, roleCode: String, currentStaffId: String): Boolean =
        employeeId.isNotBlank() &&
            employeeId != currentStaffId &&
            !roleCode.trim().equals("owner", ignoreCase = true)

    fun deletePayloadIds(ids: Collection<String>): List<String> =
        ids.map(String::trim).filter(String::isNotEmpty).distinct()

    fun selectionPreview(names: List<String>, maxShown: Int = 5): String {
        val clean = names.map(String::trim).filter(String::isNotEmpty)
        if (clean.isEmpty()) return ""
        val shown = clean.take(maxShown)
        val overflow = clean.size - shown.size
        return if (overflow > 0) "${shown.joinToString(", ")} +$overflow more" else shown.joinToString(", ")
    }

    fun visitTransitions(status: String, desk: Boolean, assigned: Boolean, customer: Boolean, future: Boolean): List<String> =
        when (status) {
            "pending" -> if (desk) listOf("confirmed", "cancelled") else if (customer && future) listOf("cancelled") else emptyList()
            "confirmed" -> when {
                desk -> listOf("checked_in", "cancelled", "no_show")
                customer && future -> listOf("cancelled")
                else -> emptyList()
            }
            "checked_in" -> when {
                desk -> listOf("in_progress", "cancelled")
                assigned -> listOf("in_progress")
                else -> emptyList()
            }
            "in_progress" -> if (desk || assigned) listOf("completed") else emptyList()
            else -> emptyList()
        }
}
