package studio.laureltrim.domain

import kotlinx.coroutines.CancellationException

/**
 * Stale-while-revalidate cache for remote view projections.
 * Marking entries stale keeps previously loaded data intact for zero-flicker background
 * revalidation; only explicit clear() (sign-out or 401 session expiry) wipes cached values.
 */
class RefreshCache<T>(private val maxEntries: Int = 48) {
    private data class Entry<T>(val value: T, val version: Int)

    private val entries = LinkedHashMap<String, Entry<T>>(16, 0.75f, true)
    private var version: Int = 0
    private var epoch: Int = 0

    val currentVersion: Int get() = synchronized(entries) { version }

    fun peek(key: String): T? = synchronized(entries) { entries[key]?.value }

    fun isFresh(key: String): Boolean = synchronized(entries) {
        val e = entries[key]
        e != null && e.version == version
    }

    fun markStale(): Int = synchronized(entries) {
        version += 1
        version
    }

    fun clear() = synchronized(entries) {
        entries.clear()
        version = 0
        epoch += 1
    }

    suspend fun load(
        key: String,
        silent: Boolean = false,
        isAuthFailure: (Throwable) -> Boolean = { false },
        fetcher: suspend () -> T
    ): T {
        val snapshotVersion: Int
        val snapshotEpoch: Int
        val existing: Entry<T>?
        synchronized(entries) {
            snapshotVersion = version
            snapshotEpoch = epoch
            existing = entries[key]
            if (existing != null && existing.version == snapshotVersion) {
                return existing.value
            }
        }
        return try {
            val fresh = fetcher()
            synchronized(entries) {
                if (epoch == snapshotEpoch) {
                    if (entries.size >= maxEntries && key !in entries) {
                        val oldest = entries.keys.firstOrNull()
                        if (oldest != null) entries.remove(oldest)
                    }
                    entries[key] = Entry(fresh, snapshotVersion)
                }
            }
            fresh
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            if (silent && existing != null && !isAuthFailure(e)) {
                existing.value
            } else {
                throw e
            }
        }
    }
}
