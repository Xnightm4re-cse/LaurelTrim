package studio.laureltrim.domain

import org.junit.Assert.*
import org.junit.Test

class CustomerCrmTest {

    @Test
    fun validPhoneAcceptsStandardFormats() {
        assertTrue(SalonRules.validPhone("+8801700000000"))
        assertTrue(SalonRules.validPhone("01700000000"))
        assertTrue(SalonRules.validPhone("1234567890"))
        assertFalse(SalonRules.validPhone("123"))
        assertFalse(SalonRules.validPhone("phone-number"))
    }

    @Test
    fun validEmailAcceptsStandardFormats() {
        assertTrue(SalonRules.validEmail("customer@example.com"))
        assertTrue(SalonRules.validEmail(""))
        assertTrue(SalonRules.validEmail("   "))
        assertFalse(SalonRules.validEmail("invalid-email"))
        assertFalse(SalonRules.validEmail("customer@.com"))
    }
}
