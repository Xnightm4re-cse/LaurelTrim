package studio.laureltrim.domain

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
        assertTrue(SalonRules.visitTransitions("checked_in",false,false,false,false).isEmpty())
    }
    @Test fun customerCanCancelFutureVisit() {
        assertEquals(listOf("cancelled"),SalonRules.visitTransitions("confirmed",false,false,true,true))
        assertTrue(SalonRules.visitTransitions("confirmed",false,false,true,false).isEmpty())
    }
}
