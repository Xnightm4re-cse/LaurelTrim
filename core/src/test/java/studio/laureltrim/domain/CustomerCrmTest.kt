package studio.laureltrim.domain

import kotlinx.coroutines.runBlocking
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

    @Test
    fun peopleFilterBuildsExactSalonViewQueryParamsAndMatchesTierDefensively() {
        val unfiltered = SalonRules.peopleFilter("", 0, "", "").toQueryParams()
        assertEquals(mapOf("search" to "", "page" to 0), unfiltered)
        assertFalse("tier" in unfiltered)
        assertFalse("inactive_days" in unfiltered)

        val regular = SalonRules.peopleFilter("", 0, "REGULAR", "").toQueryParams()
        assertEquals(mapOf("search" to "", "page" to 0, "tier" to "REGULAR"), regular)

        val premium = SalonRules.peopleFilter("nadia", 0, "PREMIUM", "").toQueryParams()
        assertEquals(mapOf("search" to "nadia", "page" to 0, "tier" to "PREMIUM"), premium)

        val eliteInactive = SalonRules.peopleFilter("", 1, "ELITE", "90").toQueryParams()
        assertEquals(
            mapOf("search" to "", "page" to 1, "tier" to "ELITE", "inactive_days" to "90"),
            eliteInactive
        )

        val premiumFilter = SalonRules.peopleFilter("", 0, "PREMIUM", "")
        assertTrue(premiumFilter.matchesTier("PREMIUM"))
        assertTrue(premiumFilter.matchesTier(" premium "))
        assertFalse(premiumFilter.matchesTier("REGULAR"))
        assertFalse(premiumFilter.matchesTier("ELITE"))
        assertFalse(premiumFilter.matchesTier(""))
        assertFalse(premiumFilter.matchesTier(null))

        val regularFilter = SalonRules.peopleFilter("", 0, "REGULAR", "")
        assertTrue(regularFilter.matchesTier("REGULAR"))
        assertTrue(regularFilter.matchesTier(""))
        assertTrue(regularFilter.matchesTier(null))
        assertFalse(regularFilter.matchesTier("PREMIUM"))

        val allFilter = SalonRules.peopleFilter("", 0, "", "")
        assertTrue(allFilter.matchesTier("REGULAR"))
        assertTrue(allFilter.matchesTier("PREMIUM"))
        assertTrue(allFilter.matchesTier("ELITE"))
    }

    @Test
    fun refreshCacheIsolatesPeopleEntriesByFullParamsKey() = runBlocking {
        val cache = RefreshCache<List<String>>()
        val fetchedParams = mutableListOf<Map<String, Any>>()

        suspend fun loadFilter(filter: PeopleFilter, response: List<String>): List<String> {
            val key = "profile-1|people|" + filter.cacheKey()
            return cache.load(key) {
                fetchedParams.add(filter.toQueryParams())
                response
            }
        }

        val allFilter = SalonRules.peopleFilter("", 0, "", "")
        val regularFilter = SalonRules.peopleFilter("", 0, "REGULAR", "")
        val premiumFilter = SalonRules.peopleFilter("", 0, "PREMIUM", "")
        val eliteFilter = SalonRules.peopleFilter("", 0, "ELITE", "")
        val inactive30Filter = SalonRules.peopleFilter("", 0, "", "30")
        val searchFilter = SalonRules.peopleFilter("imran", 0, "", "")

        assertEquals(listOf("Imran", "Nadia", "Farhan"), loadFilter(allFilter, listOf("Imran", "Nadia", "Farhan")))
        assertEquals(listOf("Imran"), loadFilter(regularFilter, listOf("Imran")))
        assertEquals(listOf("Nadia"), loadFilter(premiumFilter, listOf("Nadia")))
        assertEquals(listOf("Farhan"), loadFilter(eliteFilter, listOf("Farhan")))
        assertEquals(listOf("Farhan"), loadFilter(inactive30Filter, listOf("Farhan")))
        assertEquals(listOf("Imran"), loadFilter(searchFilter, listOf("Imran")))

        // Each distinct filter triggered its own isolated fetch (never returning cached unfiltered rows)
        assertEquals(6, fetchedParams.size)
        assertEquals(mapOf("search" to "", "page" to 0), fetchedParams[0])
        assertEquals(mapOf("search" to "", "page" to 0, "tier" to "REGULAR"), fetchedParams[1])
        assertEquals(mapOf("search" to "", "page" to 0, "tier" to "PREMIUM"), fetchedParams[2])
        assertEquals(mapOf("search" to "", "page" to 0, "tier" to "ELITE"), fetchedParams[3])
        assertEquals(mapOf("search" to "", "page" to 0, "inactive_days" to "30"), fetchedParams[4])
        assertEquals(mapOf("search" to "imran", "page" to 0), fetchedParams[5])

        // Re-selecting a cached filter hits its exact isolated entry without leaking other filters
        assertEquals(listOf("Nadia"), loadFilter(premiumFilter, listOf("SHOULD_NOT_FETCH")))
        assertEquals(6, fetchedParams.size)
    }

    @Test
    fun ownerDeleteHelpersProtectOwnerAndSelfAndNormalizePayloads() {
        assertFalse(SalonRules.isDeletableStaff("emp-1", "owner", "emp-9"))
        assertFalse(SalonRules.isDeletableStaff("emp-1", " OWNER ", "emp-9"))
        assertFalse(SalonRules.isDeletableStaff("emp-9", "manager", "emp-9"))
        assertFalse(SalonRules.isDeletableStaff("", "barber", "emp-9"))
        assertTrue(SalonRules.isDeletableStaff("emp-2", "manager", "emp-9"))
        assertTrue(SalonRules.isDeletableStaff("emp-3", "barber", "emp-9"))
        assertTrue(SalonRules.isDeletableStaff("emp-4", "receptionist", "emp-9"))

        assertEquals(
            listOf("id-1", "id-2"),
            SalonRules.deletePayloadIds(listOf(" id-1 ", "", "   ", "id-2", "id-1"))
        )

        assertEquals("", SalonRules.selectionPreview(emptyList()))
        assertEquals("Imran, Nadia", SalonRules.selectionPreview(listOf("Imran", " ", "Nadia")))
        assertEquals(
            "A, B, C, D, E +2 more",
            SalonRules.selectionPreview(listOf("A", "B", "C", "D", "E", "F", "G"))
        )
    }
}
