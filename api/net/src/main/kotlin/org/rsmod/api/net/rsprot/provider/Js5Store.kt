package org.rsmod.api.net.rsprot.provider

import com.github.michaelbull.logging.InlineLogger
import io.netty.buffer.ByteBuf
import io.netty.buffer.ByteBufUtil
import io.netty.buffer.Unpooled
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap
import it.unimi.dsi.fastutil.ints.Int2ObjectMap
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import net.rsprot.protocol.api.js5.Js5Service
import org.openrs2.cache.Js5Compression
import org.openrs2.cache.Js5CompressionType
import org.openrs2.cache.Js5MasterIndex
import org.openrs2.cache.MasterIndexFormat
import org.openrs2.cache.Store
import org.openrs2.cache.VersionTrailer

/**
 * Serves JS5 group responses. Previously every group of the cache (~245 MB) was prepared up-front
 * and kept on the heap for the lifetime of the server. Now only the index archive (255) is pinned;
 * every other group is read from [store] on demand and kept in a byte-bounded LRU (default 48 MB,
 * `-Drsmod.js5.cacheMb=N`; 0 disables caching). The on-disk cache must not change while the server
 * runs (deploys swap cache dirs only while live is stopped).
 */
class Js5Store
private constructor(
    val crc: IntArray,
    private val pinned: Int2ObjectMap<ByteBuf>,
    private val store: Store,
    private val maxCacheBytes: Long,
) {
    private val lock = Any()
    private var cachedBytes = 0L
    private val lru = Int2ObjectLinkedOpenHashMap<ByteBuf>(1024)

    fun response(archive: Int, group: Int): ByteBuf {
        val key = (archive shl 16) or group
        pinned.getOrDefault(key, null)?.let { return it }
        synchronized(lock) {
            lru.getAndMoveToLast(key)?.let { return it }
            val data =
                try {
                    store.read(archive, group)
                } catch (e: Exception) {
                    error("Response does not exist for $archive:$group. ($e)")
                }
            VersionTrailer.strip(data)
            val response = prepare(archive, group, data)
            if (maxCacheBytes > 0) {
                cachedBytes += response.capacity()
                lru.putAndMoveToLast(key, response)
                while (cachedBytes > maxCacheBytes && lru.size > 1) {
                    cachedBytes -= lru.removeFirst().capacity()
                }
            }
            return response
        }
    }

    companion object {
        private val logger = InlineLogger()

        private val DEFAULT_CACHE_MB: Long =
            System.getProperty("rsmod.js5.cacheMb")?.toLongOrNull() ?: 48L

        fun from(store: Store): Js5Store {
            val masterIndex = Js5MasterIndex.create(store)
            masterIndex.format = MasterIndexFormat.VERSIONED

            val pinned = Int2ObjectOpenHashMap<ByteBuf>()
            for (group in store.list(Store.ARCHIVESET)) {
                val data = store.read(Store.ARCHIVESET, group)
                pinned[(Store.ARCHIVESET shl 16) or group] =
                    prepare(Store.ARCHIVESET, group, data)
            }
            pinned[(Store.ARCHIVESET shl 16) or Store.ARCHIVESET] =
                prepare(Store.ARCHIVESET, Store.ARCHIVESET, generateMasterResponse(masterIndex))

            val crc = masterIndex.entries.map { it.checksum }.toIntArray()
            if (System.getProperty("rsmod.js5.verify") == "true") {
                verify(store, Js5Store(crc, pinned, store, 0L))
            }
            return Js5Store(crc, pinned, store, DEFAULT_CACHE_MB * 1024 * 1024)
        }

        /** CI self-check: every group served lazily must equal the old eager response. */
        private fun verify(store: Store, lazy: Js5Store) {
            var groups = 0
            var mismatches = 0
            for (archive in store.list()) {
                for (group in store.list(archive)) {
                    val data = store.read(archive, group)
                    if (archive != Store.ARCHIVESET) VersionTrailer.strip(data)
                    val eager = prepare(archive, group, data)
                    if (!ByteBufUtil.equals(eager, lazy.response(archive, group))) {
                        if (mismatches < 10) logger.error { "js5verify mismatch $archive:$group" }
                        mismatches++
                    }
                    groups++
                }
            }
            logger.info { "js5verify: $groups groups, $mismatches mismatches" }
            check(mismatches == 0) { "js5verify: $mismatches mismatching groups" }
        }

        /** Wraps [buf] as a JS5 response and releases [buf]. */
        private fun prepare(archive: Int, group: Int, buf: ByteBuf): ByteBuf {
            val readableBytes = buf.readableBytes()
            val output = Unpooled.buffer(readableBytes + 8 + (readableBytes / 512))
            Js5Service.prepareJs5Buffer(archive, group, buf, output)
            buf.release(buf.refCnt())
            return Unpooled.unreleasableBuffer(output)
        }

        private fun generateMasterResponse(masterIndex: Js5MasterIndex): ByteBuf {
            val buf = Unpooled.buffer()
            masterIndex.write(buf)
            return Js5Compression.compress(buf, Js5CompressionType.UNCOMPRESSED)
        }
    }
}
