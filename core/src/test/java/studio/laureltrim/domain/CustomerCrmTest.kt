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
}
