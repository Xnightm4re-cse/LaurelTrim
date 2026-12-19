package studio.laureltrim.domain

import org.junit.Assert.*
import org.junit.Test

class CustomerCrmTest {

    @Test
    fun validPhoneAcceptsStandardFormats() {
        assertTrue(SalonRules.validPhone("+8801700000000"))
        assertTrue(SalonRules.validPhone("+880 1700-000000"))
        assertTrue(SalonRules.validPhone("(017) 0000-0000"))
        assertTrue(SalonRules.validPhone("01700000000"))
        assertTrue(SalonRules.validPhone("1234567890"))
        assertFalse(SalonRules.validPhone("123"))
        assertFalse(SalonRules.validPhone("phone-number"))
        assertFalse(SalonRules.validPhone("   "))
    }

    @Test
    fun validEmailAcceptsStandardFormats() {
        assertTrue(SalonRules.validEmail("customer@example.com"))
        assertTrue(SalonRules.validEmail(""))
        assertTrue(SalonRules.validEmail("   "))
        assertFalse(SalonRules.validEmail("invalid-email"))
        assertFalse(SalonRules.validEmail("customer@.com"))
    }

    @Test
    fun crmFieldValidationPreservesOptionalBlanksAndReportsErrors() {
        assertNull(SalonRules.fieldError("phone", "", required = false))
        assertNull(SalonRules.fieldError("phone", "   ", required = false))
        assertNull(SalonRules.fieldError("phone", "+880 1712-345678", required = true))
        assertNotNull(SalonRules.fieldError("phone", "123", required = false))
        assertNull(SalonRules.fieldError("email", "", required = false))
        assertNull(SalonRules.fieldError("email", "guest@salon.com", required = false))
        assertNotNull(SalonRules.fieldError("email", "bad-email", required = false))
    }

    @Test
    fun peopleFilterNormalizesTierActivityAndProducesDistinctCacheKeys() {
        val all = SalonRules.peopleFilter(search = "  imran  ", page = -2, tier = "", inactiveDays = "")
        assertEquals("imran", all.search)
        assertEquals(0, all.page)
        assertNull(all.tier)
        assertNull(all.inactiveDays)

        val regular = SalonRules.peopleFilter("imran", 0, "regular", "")
        val premium = SalonRules.peopleFilter("imran", 0, "PREMIUM", "")
        val elite = SalonRules.peopleFilter("imran", 0, " Elite ", "")
        val inactive30 = SalonRules.peopleFilter("imran", 0, "PREMIUM", "30")
        val inactive60 = SalonRules.peopleFilter("imran", 0, "PREMIUM", "60")
        val inactiveInvalid = SalonRules.peopleFilter("imran", 0, "ALL", "abc")
        val inactiveZero = SalonRules.peopleFilter("imran", 0, "REGULAR", "0")

        assertEquals("REGULAR", regular.tier)
        assertEquals("PREMIUM", premium.tier)
        assertEquals("ELITE", elite.tier)
        assertEquals(30, inactive30.inactiveDays)
        assertEquals(60, inactive60.inactiveDays)
        assertNull(inactiveInvalid.tier)
        assertNull(inactiveInvalid.inactiveDays)
        assertNull(inactiveZero.inactiveDays)

        val distinctKeys = setOf(
            all.cacheKey(),
            regular.cacheKey(),
            premium.cacheKey(),
            elite.cacheKey(),
            inactive30.cacheKey(),
            inactive60.cacheKey()
        )
        assertEquals(6, distinctKeys.size)
        assertEquals(all.cacheKey(), SalonRules.peopleFilter("imran", 0, "All Tiers", "0").cacheKey())
    }
}
