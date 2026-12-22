package com.nontonin.app

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Media3 [DataSource] that streams Hydrax / Abyss R2 MP4 sources directly inside ExoPlayer
 * without WebView or a local proxy server:
 * - Decrypts the first 64 KB header block once via AES-CTR (`MD5(lastPathSegment)`) when needed.
 * - Reads offsets >= 64 KB directly via HTTP Range requests from the CDN.
 * - Seamlessly stitches multi-part R2 segments (`partSize > 0`, URLs `<base>`, `<base>1`, `<base>2`, ...).
 */
@OptIn(UnstableApi::class)
class HydraxR2DataSource(
    private val spec: HydraxExtractor.R2SourceSpec,
    private val httpFactory: DataSource.Factory,
    private val headerCache: ConcurrentHashMap<String, ByteArray>
) : BaseDataSource(/* isNetwork= */ true) {

    companion object {
        const val HEADER_CRYPT_LIMIT = 65_536
    }

    private var activeUri: Uri? = null
    private var currentPos: Long = 0L
    private var bytesRemaining: Long = 0L
    private var opened = false

    private var upstream: DataSource? = null
    private var upstreamPartIdx: Long = -1L
    private var upstreamExpectedPos: Long = -1L

    override fun open(dataSpec: DataSpec): Long {
        activeUri = dataSpec.uri
        transferInitializing(dataSpec)

        val totalSize = spec.totalSize
        val pos = dataSpec.position
        if (pos < 0L || pos > totalSize) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        currentPos = pos
        val available = totalSize - pos
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            minOf(dataSpec.length, available)
        } else {
            available
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining <= 0L) return C.RESULT_END_OF_INPUT

        val toRead = minOf(length.toLong(), bytesRemaining).toInt()
        if (currentPos < HEADER_CRYPT_LIMIT.toLong()) {
            val header = ensureDecryptedHeader()
            val posInHeader = currentPos.toInt()
            if (posInHeader < header.size) {
                val n = minOf(toRead, header.size - posInHeader)
                System.arraycopy(header, posInHeader, buffer, offset, n)
                currentPos += n
                bytesRemaining -= n
                bytesTransferred(n)
                return n
            }
        }

        // Stream directly from the appropriate R2 part for bytes >= 64 KB.
        while (true) {
            val partSize = spec.partSize
            val partIdx = if (partSize > 0L) currentPos / partSize else 0L
            val partStart = if (partSize > 0L) partIdx * partSize else 0L
            val partEndExcl = if (partSize > 0L) minOf(spec.totalSize, partStart + partSize) else spec.totalSize
            val partRemaining = partEndExcl - currentPos
            if (partRemaining <= 0L) return C.RESULT_END_OF_INPUT

            val partOffset = currentPos - partStart
            val ds = ensureUpstream(partIdx, partOffset, minOf(bytesRemaining, partRemaining))
            val maxThisRead = minOf(toRead.toLong(), partRemaining).toInt()
            val n = ds.read(buffer, offset, maxThisRead)
            if (n == C.RESULT_END_OF_INPUT) {
                closeUpstream()
                if (partEndExcl < spec.totalSize && currentPos == partEndExcl) {
                    continue
                }
                return C.RESULT_END_OF_INPUT
            }
            if (n > 0) {
                currentPos += n
                bytesRemaining -= n
                upstreamExpectedPos += n
                bytesTransferred(n)
            }
            return n
        }
    }

    private fun ensureDecryptedHeader(): ByteArray {
        headerCache[spec.baseUrl]?.let { return it }
        synchronized(headerCache) {
            headerCache[spec.baseUrl]?.let { return it }
            val fetchLen = minOf(HEADER_CRYPT_LIMIT.toLong(), spec.totalSize).toInt()
            val raw = ByteArray(fetchLen)
            val ds = httpFactory.createDataSource()
            try {
                val headerSpec = DataSpec.Builder()
                    .setUri(Uri.parse(spec.baseUrl))
                    .setPosition(0L)
                    .setLength(fetchLen.toLong())
                    .setHttpRequestHeaders(spec.headers)
                    .build()
                ds.open(headerSpec)
                var totalRead = 0
                while (totalRead < fetchLen) {
                    val r = ds.read(raw, totalRead, fetchLen - totalRead)
                    if (r == C.RESULT_END_OF_INPUT) break
                    totalRead += r
                }
                if (totalRead <= 0) {
                    throw IOException("Empty Hydrax header response")
                }
                val trimmed = if (totalRead == fetchLen) raw else raw.copyOf(totalRead)
                val keySeed = spec.baseUrl.substringAfterLast('/')
                val dec = HydraxExtractor.decryptR2HeaderIfEncrypted(trimmed, keySeed)
                headerCache[spec.baseUrl] = dec
                return dec
            } finally {
                try { ds.close() } catch (_: Throwable) {}
            }
        }
    }

    private fun ensureUpstream(partIdx: Long, partOffset: Long, length: Long): DataSource {
        val cur = upstream
        if (cur != null && upstreamPartIdx == partIdx && upstreamExpectedPos == currentPos) {
            return cur
        }
        closeUpstream()
        val ds = httpFactory.createDataSource()
        val partUrl = if (partIdx <= 0L) spec.baseUrl else "${spec.baseUrl}$partIdx"
        val partSpec = DataSpec.Builder()
            .setUri(Uri.parse(partUrl))
            .setPosition(partOffset)
            .setLength(length)
            .setHttpRequestHeaders(spec.headers)
            .build()
        ds.open(partSpec)
        upstream = ds
        upstreamPartIdx = partIdx
        upstreamExpectedPos = currentPos
        return ds
    }

    private fun closeUpstream() {
        val cur = upstream
        upstream = null
        upstreamPartIdx = -1L
        upstreamExpectedPos = -1L
        if (cur != null) {
            try { cur.close() } catch (_: Throwable) {}
        }
    }

    override fun getUri(): Uri? = activeUri

    override fun close() {
        activeUri = null
        closeUpstream()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    /**
     * Routes `hydrax-r2://...` URIs to [HydraxR2DataSource] and all other URIs (subtitles,
     * standard HLS/MP4) to [httpFactory].
     */
    class RoutingFactory(
        private val specs: Map<String, HydraxExtractor.R2SourceSpec>,
        private val httpFactory: DataSource.Factory
    ) : DataSource.Factory {
        private val headerCache = ConcurrentHashMap<String, ByteArray>()

        override fun createDataSource(): DataSource = RoutingDataSource(specs, httpFactory, headerCache)
    }

    private class RoutingDataSource(
        private val specs: Map<String, HydraxExtractor.R2SourceSpec>,
        private val httpFactory: DataSource.Factory,
        private val headerCache: ConcurrentHashMap<String, ByteArray>
    ) : DataSource {
        private val listeners = ArrayList<TransferListener>()
        private var delegate: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            delegate?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val key = dataSpec.uri.toString()
            val spec = specs[key]
            val ds = if (spec != null) {
                HydraxR2DataSource(spec, httpFactory, headerCache)
            } else {
                httpFactory.createDataSource()
            }
            for (l in listeners) ds.addTransferListener(l)
            delegate = ds
            return ds.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri? = delegate?.uri

        override fun getResponseHeaders(): Map<String, List<String>> {
            return delegate?.responseHeaders ?: emptyMap()
        }

        override fun close() {
            val d = delegate
            delegate = null
            d?.close()
        }
    }
}
