package studio.laureltrim.domain

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import studio.laureltrim.contract.ApiError

class RefreshCacheTest {
    @Test
    fun markStalePreservesLoadedDataAndAtomicallySwapsOnBackgroundRefresh() = runBlocking {
        val cache = RefreshCache<String>()
        var calls = 0

        val initial = cache.load("visits") { calls++; "v1" }
        assertEquals("v1", initial)
        assertEquals("v1", cache.peek("visits"))
        assertTrue(cache.isFresh("visits"))

        // Fresh hit avoids extra network call
        assertEquals("v1", cache.load("visits") { calls++; "should-not-run" })
        assertEquals(1, calls)

        // 60s silent fallback marks stale WITHOUT wiping cached data
        cache.markStale()
        assertEquals("v1", cache.peek("visits"))
        assertFalse(cache.isFresh("visits"))

        // Background revalidation swaps atomically on success
        val refreshed = cache.load("visits", silent = true) { calls++; "v2" }
        assertEquals("v2", refreshed)
        assertEquals("v2", cache.peek("visits"))
        assertTrue(cache.isFresh("visits"))
        assertEquals(2, calls)
    }

    @Test
    fun silentRefreshPreservesExistingDataOnTransientNetworkFailure() = runBlocking {
        val cache = RefreshCache<String>()
        cache.load("people") { "cached-customers" }
        cache.markStale()

        val result = cache.load(
            key = "people",
            silent = true,
            isAuthFailure = { it is ApiError && it.status == 401 }
        ) {
            throw IOException("temporary offline blip")
        }

        assertEquals("cached-customers", result)
        assertEquals("cached-customers", cache.peek("people"))
    }

    @Test
    fun initialLoadErrorAndAuthFailureStillPropagateAndClearDropsCache() = runBlocking {
        val cache = RefreshCache<String>()

        // Initial load without prior data must surface error
        val initialError = runCatching {
            cache.load("visits", silent = false) { throw IOException("offline") }
        }.exceptionOrNull()
        assertTrue(initialError is IOException)
        assertNull(cache.peek("visits"))

        // Seed cache, mark stale, and ensure 401 still propagates during silent refresh
        cache.load("visits") { "loaded" }
        cache.markStale()
        val authError = runCatching {
            cache.load(
                key = "visits",
                silent = true,
                isAuthFailure = { it is ApiError && it.status == 401 }
            ) {
                throw ApiError(401, "Session expired")
            }
        }.exceptionOrNull()
        assertTrue(authError is ApiError && authError.status == 401)

        // Explicit clear (logout / 401) wipes all cached values
        cache.clear()
        assertNull(cache.peek("visits"))
    }
}
