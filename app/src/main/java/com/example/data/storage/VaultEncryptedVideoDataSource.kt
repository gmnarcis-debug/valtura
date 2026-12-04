package com.example.data.storage

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.example.core.crypto.VaultChunkedMediaReader
import com.example.domain.model.VaultMediaReadLease
import java.io.IOException
import kotlin.math.min

/**
 * Custom Media3 [DataSource] streaming encrypted `.vltr` video chunks directly from
 * [VaultChunkedMediaReader] without writing decrypted files to disk or buffering
 * the entire video in RAM.
 */
@OptIn(UnstableApi::class)
class VaultEncryptedVideoDataSource(
    private val lease: VaultMediaReadLease
) : BaseDataSource(/* isNetwork = */ false) {

    private var reader: VaultChunkedMediaReader? = null
    private var currentUri: Uri? = null
    private var currentPosition: Long = 0L
    private var bytesRemaining: Long = 0L
    private var opened: Boolean = false

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        if (!lease.isActive()) {
            throw IOException("VAULT_PLAYBACK_LOCKED")
        }
        val expectedScheme = VAULT_MEDIA_SCHEME
        if (dataSpec.uri.scheme != expectedScheme) {
            throw IOException("UNSUPPORTED_VAULT_URI_SCHEME")
        }

        transferInitializing(dataSpec)

        runCatching { reader?.close() }
        reader = null
        val openedReader = lease.openChunkReader()
        reader = openedReader
        val totalSize = openedReader.totalPlaintextBytes
        val requestedPos = dataSpec.position
        if (requestedPos < 0L || requestedPos > totalSize) {
            close()
            throw IOException("INVALID_DATA_SPEC_POSITION")
        }

        currentPosition = requestedPos
        val available = totalSize - requestedPos
        bytesRemaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            available
        } else {
            min(dataSpec.length, available)
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!lease.isActive()) {
            close()
            throw IOException("VAULT_PLAYBACK_LOCKED")
        }
        if (bytesRemaining <= 0L) {
            return C.RESULT_END_OF_INPUT
        }
        val activeReader = reader ?: throw IOException("DATA_SOURCE_NOT_OPEN")
        val bytesToRead = min(length.toLong(), bytesRemaining).toInt()
        val readCount = activeReader.readAt(currentPosition, buffer, offset, bytesToRead)
        if (readCount <= 0) {
            return C.RESULT_END_OF_INPUT
        }
        currentPosition += readCount
        bytesRemaining -= readCount
        bytesTransferred(readCount)
        return readCount
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        currentUri = null
        runCatching { reader?.close() }
        reader = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(
        private val lease: VaultMediaReadLease
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = VaultEncryptedVideoDataSource(lease)
    }

    companion object {
        const val VAULT_MEDIA_SCHEME = "vaultora-media"

        fun buildItemUri(itemId: String): Uri =
            Uri.Builder()
                .scheme(VAULT_MEDIA_SCHEME)
                .authority("item")
                .appendPath(itemId)
                .build()
    }
}
