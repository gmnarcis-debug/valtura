package com.example.data.storage

import android.util.LruCache
import com.example.core.common.ByteArrayUtils

/**
 * Strictly volatile in-memory LRU cache for decrypted thumbnail bytes while the vault is unlocked.
 *
 * Security invariants:
 * - Zero disk/cacheDir persistence.
 * - Keys include `sessionGeneration` so stale session entries can never collide.
 * - Evicted and cleared entries are explicitly wiped in memory.
 */
class VaultThumbnailMemoryCache(
    maxBytes: Int = DEFAULT_MAX_BYTES
) {
    private val cache = object : LruCache<String, ByteArray>(maxBytes) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: ByteArray?,
            newValue: ByteArray?
        ) {
            if (oldValue != null && oldValue !== newValue) {
                ByteArrayUtils.wipe(oldValue)
            }
        }
    }

    fun get(sessionGeneration: Long, itemId: String): ByteArray? {
        return cache.get(cacheKey(sessionGeneration, itemId))?.copyOf()
    }

    fun put(sessionGeneration: Long, itemId: String, thumbnailBytes: ByteArray) {
        if (thumbnailBytes.isEmpty() || thumbnailBytes.size > MAX_SINGLE_ENTRY_BYTES) return
        cache.put(cacheKey(sessionGeneration, itemId), thumbnailBytes.copyOf())
    }

    fun removeItemAcrossSessions(itemId: String) {
        val suffix = ":$itemId"
        val snapshot = cache.snapshot().keys.filter { it.endsWith(suffix) }
        snapshot.forEach { cache.remove(it) }
    }

    fun wipeAll() {
        cache.evictAll()
    }

    private fun cacheKey(sessionGeneration: Long, itemId: String): String =
        "$sessionGeneration:$itemId"

    companion object {
        const val DEFAULT_MAX_BYTES = 8 * 1024 * 1024 // 8 MiB compressed thumbnails
        const val MAX_SINGLE_ENTRY_BYTES = 512 * 1024
    }
}
