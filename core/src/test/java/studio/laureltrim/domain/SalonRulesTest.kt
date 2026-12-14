package studio.laureltrim.domain

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SalonRulesTest {
    @Test fun sessionRefreshHasClockSkewAllowance() {
        val s = Session("a","r","u",200)
        assertFalse(s.needsRefresh(139))
        assertTrue(s.needsRefresh(140))
    }
    @Test fun bookingChangesInvalidateTheSelectedTime() {
        val date = LocalDate.of(2027, 1, 5)
        val draft = BookingSelection("service", null, date, Instant.parse("2027-01-05T04:30:00Z"))
        assertNull(draft.withDate(date.plusDays(1)).start)
        assertNull(draft.withStylist("new").start)
    }
    @Test fun chargesUseDecimalCurrency() {
        assertEquals("BDT 0.10", SalonRules.money("0.1","BDT"))
        assertEquals("BDT 2562.90", SalonRules.money("2562.895","BDT"))
        assertEquals("—", SalonRules.money("invalid","BDT"))
    }
    @Test fun onlyHttpsConfigurationIsAccepted() {
        assertTrue(SalonRules.validServer("https://salon.supabase.co"))
        assertFalse(SalonRules.validServer("http://salon.supabase.co"))
        assertFalse(SalonRules.validServer("https://user@salon.supabase.co"))
        assertFalse(SalonRules.validServer(""))
    }
    @Test fun hostedCheckoutIsRestrictedToMerchantSites() {
        assertTrue(SalonRules.checkoutLink("https://securepay.sslcommerz.com/pay"))
        assertFalse(SalonRules.checkoutLink("https://securepay.sslcommerz.com.invalid/pay"))
        assertFalse(SalonRules.checkoutLink("https://securepay.sslcommerz.com:8888/pay"))
    }
    @Test fun salonTimeUsesBranchTimezoneAcrossMidnight() {
        assertEquals("2027-01-06 00:30", SalonRules.time("2027-01-05T18:30:00Z",ZoneId.of("Asia/Dhaka"),"yyyy-MM-dd HH:mm"))
    }
    @Test fun completedVisitIsTerminal() {
        assertEquals(emptyList<String>(),SalonRules.visitTransitions("completed",true,true,true,true))
    }
    @Test fun stylistCanAdvanceAssignedCheckedInVisit() {
        assertEquals(listOf("in_progress"),SalonRules.visitTransitions("checked_in",false,true,false,false))
        assertEquals(listOf("in_progress","cancelled"),SalonRules.visitTransitions("checked_in",true,false,false,false))
        assertTrue(SalonRules.visitTransitions("checked_in",false,false,false,false).isEmpty())
    }
    @Test fun customerCanCancelFutureVisit() {
        assertEquals(listOf("cancelled"),SalonRules.visitTransitions("confirmed",false,false,true,true))
        assertTrue(SalonRules.visitTransitions("confirmed",false,false,true,false).isEmpty())
    }
    @Test fun stockDeltaSupportsDecimalAndNegativeInputsWithoutRequiringMinusKey() {
        assertEquals(BigDecimal("4.50"), SalonRules.stockDelta("purchase", "4.50"))
        assertNull(SalonRules.stockDelta("purchase", "-2.0"))
        assertNull(SalonRules.stockDelta("purchase", "0"))
        assertEquals(BigDecimal("-2.5"), SalonRules.stockDelta("usage", "2.5"))
        assertEquals(BigDecimal("-2.5"), SalonRules.stockDelta("usage", "-2.5"))
        assertNull(SalonRules.stockDelta("usage", "0.0"))
        assertEquals(BigDecimal("1.25"), SalonRules.stockDelta("adjustment", "1.25", decrease = false))
        assertEquals(BigDecimal("-1.25"), SalonRules.stockDelta("adjustment", "1.25", decrease = true))
        assertEquals(BigDecimal("-1.25"), SalonRules.stockDelta("adjustment", "-1.25", decrease = false))
        assertNull(SalonRules.stockDelta("adjustment", "abc", decrease = true))
    }
    @Test fun shiftWindowRequiresClosingAfterOpeningAndFormatsTime() {
        assertTrue(SalonRules.validShiftWindow("09:00", "18:30"))
        assertFalse(SalonRules.validShiftWindow("18:00", "18:00"))
        assertFalse(SalonRules.validShiftWindow("20:00", "09:00"))
        assertFalse(SalonRules.validShiftWindow("invalid", "18:00"))
        assertEquals("09:00", SalonRules.formatShiftTime("09:00:00"))
        assertEquals("18:30", SalonRules.formatShiftTime("18:30"))
        assertNull(SalonRules.fieldError("time", "09:30", required = true))
        assertNotNull(SalonRules.fieldError("time", "25:99", required = true))
    }
    @Test fun compensationSummaryOmitsRedactedPayrollAndFormatsAuthorizedValues() {
        assertNull(SalonRules.compensationSummary("", "", "BDT"))
        assertNull(SalonRules.compensationSummary("   ", "  ", "BDT"))
        assertEquals("Salary · BDT 25000.00 · 15% commission", SalonRules.compensationSummary("25000", "15", "BDT"))
        assertEquals("Salary · BDT 25000.00", SalonRules.compensationSummary("25000", "", "BDT"))
    }
    @Test fun payrollEmployeeLabelFormatsActiveAndInactiveStaffWithoutSalary() {
        assertEquals("Nadia · LT-4", SalonRules.payrollEmployeeLabel("Nadia", "LT-4", active = true))
        assertEquals("Nadia · LT-4 (Inactive)", SalonRules.payrollEmployeeLabel("Nadia", "LT-4", active = false))
        assertEquals("Nadia", SalonRules.payrollEmployeeLabel("Nadia", "", active = true))
    }

    @Test fun passwordValidationEnforcesMinimumTenCharsAndConfirmation() {
        assertNull(SalonRules.passwordError(""))
        assertNotNull(SalonRules.passwordError("short9999"))
        assertNull(SalonRules.passwordError("StrongPass10"))
        assertNotNull(SalonRules.passwordError("StrongPass10", "Different10"))
        assertNull(SalonRules.passwordError("StrongPass10", "StrongPass10"))
        assertNotNull(SalonRules.passwordError("a".repeat(129), "a".repeat(129)))
        assertFalse(SalonRules.canSubmitPasswordChange("short9999", "short9999"))
        assertFalse(SalonRules.canSubmitPasswordChange("StrongPass10", "Mismatch10"))
        assertTrue(SalonRules.canSubmitPasswordChange("StrongPass10", "StrongPass10"))
    }

    @Test fun unreadBadgeFormattingCapsAtNinetyNinePlus() {
        assertNull(SalonRules.unreadBadgeText(-1))
        assertNull(SalonRules.unreadBadgeText(0))
        assertEquals("1", SalonRules.unreadBadgeText(1))
        assertEquals("99", SalonRules.unreadBadgeText(99))
        assertEquals("99+", SalonRules.unreadBadgeText(100))
    }

    @Test fun photoSizingDownscalesLongEdgeAndNeverUpscales() {
        assertEquals(1600 to 1200, SalonRules.photoTargetDimensions(4000, 3000))
        assertEquals(1200 to 1600, SalonRules.photoTargetDimensions(3000, 4000))
        assertEquals(800 to 600, SalonRules.photoTargetDimensions(800, 600))
        assertEquals(1600 to 4, SalonRules.photoTargetDimensions(4000, 10))
        assertEquals(2, SalonRules.photoSampleSize(4000, 3000))
        assertEquals(4, SalonRules.photoSampleSize(8000, 6000))
        assertEquals(1, SalonRules.photoSampleSize(1600, 1200))
        assertEquals(listOf(82, 72, 62, 52, 42, 32), SalonRules.jpegQualitySteps())
        assertTrue(SalonRules.MAX_PHOTO_UPLOAD_BYTES < 5_242_880)
    }
}
