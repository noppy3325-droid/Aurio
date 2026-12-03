package jp.noppy.lumamusic.playback

import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.data.TagStudioException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch

/** Keeps playback's file descriptors out of an in-place tag write or restore. */
@OptIn(UnstableApi::class)
internal class PlaybackFileAccess {
    private data class FileKey(val authority: String?, val id: String)

    private class Write(val file: FileKey) {
        val readersClosed = CompletableDeferred<Unit>()
        val finished = CountDownLatch(1)
    }

    private val lock = Any()
    private val writes = Mutex()
    private val readers = mutableMapOf<FileKey, Int>()
    private var currentWrite: Write? = null

    // Installed and invoked on the player's application thread.
    var releasePlayback: ((Uri, Boolean) -> (() -> Unit)?)? = null

    private fun key(uri: Uri): FileKey {
        val documentId = if (uri.scheme == "content") {
            runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        } else null
        return if (documentId == null) FileKey(null, uri.toString()) else FileKey(uri.authority, documentId)
    }

    fun isSameFile(first: Uri, second: Uri): Boolean = key(first) == key(second)

    fun wrap(factory: DataSource.Factory): DataSource.Factory = DataSource.Factory {
        val delegate = factory.createDataSource()
        object : DataSource by delegate {
            private var opened: FileKey? = null

            override fun open(dataSpec: DataSpec): Long {
                val file = key(dataSpec.uri)
                acquireRead(file)
                opened = file
                return delegate.open(dataSpec)
            }

            override fun close() {
                try {
                    delegate.close()
                } finally {
                    opened?.let(::releaseRead)
                    opened = null
                }
            }
        }
    }

    private fun acquireRead(file: FileKey) {
        while (true) {
            val write = synchronized(lock) {
                currentWrite?.takeIf { it.file == file } ?: run {
                    readers[file] = (readers[file] ?: 0) + 1
                    return
                }
            }
            try {
                write.finished.await()
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Playback file open cancelled").apply { initCause(error) }
            }
        }
    }

    private fun releaseRead(file: FileKey) {
        synchronized(lock) {
            val remaining = (readers[file] ?: 1) - 1
            if (remaining > 0) readers[file] = remaining else {
                readers.remove(file)
                currentWrite?.takeIf { it.file == file }?.readersClosed?.complete(Unit)
            }
        }
    }

    suspend fun withWriteAccess(uri: Uri, operation: suspend () -> Unit) = writes.withLock {
        val write = Write(key(uri))
        val hasReaders = synchronized(lock) {
            currentWrite = write
            readers.containsKey(write.file).also { if (!it) write.readersClosed.complete(Unit) }
        }
        var resume: (() -> Unit)? = null
        try {
            withContext(Dispatchers.Main.immediate) { resume = releasePlayback?.invoke(uri, hasReaders) }
            if (withTimeoutOrNull(8_000) { write.readersClosed.await() } == null) {
                throw TagStudioException(R.string.studio_tag_active)
            }
            operation()
        } finally {
            synchronized(lock) { currentWrite = null }
            write.finished.countDown()
            withContext(Dispatchers.Main.immediate + NonCancellable) { resume?.invoke() }
        }
    }
}
