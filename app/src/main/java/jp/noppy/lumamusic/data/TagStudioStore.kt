package jp.noppy.lumamusic.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants
import jp.noppy.lumamusic.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.images.Artwork
import org.jaudiotagger.tag.images.ArtworkFactory
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID

internal data class TagSnapshot(val values: Map<FieldKey, String>, val sourceDigest: String)

internal sealed interface TagArtworkEdit {
    data object Keep : TagArtworkEdit
    data object Remove : TagArtworkEdit
    data class Replace(val uri: Uri) : TagArtworkEdit
}

internal class TagStudioException(val messageId: Int, cause: Throwable? = null) : Exception(cause)
internal enum class TagRecovery { NONE, RECONCILE, RESTORE, UNAVAILABLE }
private data class TagWriteRecord(val id: String, val uri: String, val original: String, val edited: String, val writing: Boolean)

internal val editableFields = listOf(
    FieldKey.TITLE, FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.ALBUM_ARTIST,
    FieldKey.GENRE, FieldKey.YEAR, FieldKey.TRACK, FieldKey.DISC_NO, FieldKey.LYRICS,
)

internal class TagStudioStore(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun extension(uri: Uri): String? = runCatching {
        DocumentsContract.getDocumentId(uri).substringAfterLast('.', "").lowercase()
            .takeIf { it in supportedExtensions }
    }.getOrNull()

    fun canWrite(uri: Uri): Boolean {
        if (uri.authority != "com.android.externalstorage.documents" || !DocumentsContract.isTreeUri(uri)) return false
        val treeId = DocumentsContract.getTreeDocumentId(uri)
        return resolver.persistedUriPermissions.any {
            it.uri.authority == uri.authority && it.isWritePermission &&
                DocumentsContract.isTreeUri(it.uri) && DocumentsContract.getTreeDocumentId(it.uri) == treeId
        } && runCatching {
            val column = DocumentsContract.Document.COLUMN_FLAGS
            resolver.query(uri, arrayOf(column), null, null, null)?.use {
                it.moveToFirst() && it.getInt(0) and DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0
            } ?: false
        }.getOrDefault(false)
    }

    fun grantWrite(target: Uri, tree: Uri): Boolean {
        if (target.authority != tree.authority || DocumentsContract.getTreeDocumentId(target) !=
            DocumentsContract.getTreeDocumentId(tree)) return false
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(tree, flags)
        return canWrite(target)
    }

    fun read(uri: Uri): TagSnapshot {
        val extension = extension(uri) ?: throw TagStudioException(R.string.studio_tag_unsupported)
        TagOptionSingleton.getInstance().isAndroid = true
        if (recovery(uri) != TagRecovery.NONE) throw TagStudioException(R.string.studio_tag_recovery_failed)
        val working = File.createTempFile("track-tags-", ".$extension", context.cacheDir)
        return try {
            copyFrom(uri, working)
            val tag = readTagFile(working).tag
            TagSnapshot(editableFields.associateWith { tag?.getFirst(it).orEmpty() }, working.digest())
        } finally { working.delete() }
    }

    suspend fun write(
        uri: Uri, snapshot: TagSnapshot, values: Map<FieldKey, String>, artwork: TagArtworkEdit,
        checkPlayback: suspend () -> Unit, publish: suspend (Long, Long, String?) -> Unit,
        commit: (suspend (suspend () -> Unit) -> Unit)? = null,
    ) {
        val extension = extension(uri) ?: throw TagStudioException(R.string.studio_tag_unsupported)
        if (!canWrite(uri)) throw TagStudioException(R.string.studio_tag_access)
        checkPlayback()
        val backup = recoveryFile(uri, extension)
        val journal = journal(backup)
        if (recovery(uri) != TagRecovery.NONE) throw TagStudioException(R.string.studio_tag_recovery_failed)
        val length = resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)
            ?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L } ?: 0L
        if (length > context.filesDir.usableSpace / 2) throw TagStudioException(R.string.studio_tag_storage)
        check(backup.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
        val original = File(backup.path + ".pending")
        val working = File.createTempFile("track-tags-", ".$extension", context.cacheDir)
        try {
            TagOptionSingleton.getInstance().isAndroid = true
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                original.outputStream().use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            if (original.digest() != snapshot.sourceDigest) throw TagStudioException(R.string.studio_tag_external_change)
            original.copyTo(working, overwrite = true)
            val audio = readTagFile(working)
            val tag = audio.getTagOrCreateAndSetDefault()
            val changed = values.filter { (key, value) -> snapshot.values[key] != value }
            changed.forEach { (key, value) ->
                if (value.isEmpty()) tag.deleteField(key) else tag.setField(key, value)
            }
            val cover = (artwork as? TagArtworkEdit.Replace)?.let { image(it.uri) }
            if (artwork != TagArtworkEdit.Keep) replaceFrontCover(tag, cover)
            audio.commit()
            val parsed = readTagFile(working).tag
            check(changed.all { (key, value) -> parsed?.getFirst(key).orEmpty() == value })
            if (cover != null) check(parsed?.artworkList?.any { it.binaryData.contentEquals(cover.bytes) } == true)
            if (artwork == TagArtworkEdit.Remove) check(parsed?.artworkList.orEmpty().none(::isFrontCover))
            check(audioSignature(original) == audioSignature(working))
            val resultDigest = working.digest()
            val embedded = parsed?.getFirst(FieldKey.LYRICS)?.ifEmpty { null }

            val writeBack: suspend () -> Unit = { withContext(NonCancellable) {
                // A verified original is kept beyond the cache lifetime until the write finishes.
                check(uriDigest(uri) == snapshot.sourceDigest) { "Track changed while staging" }
                checkPlayback()
                val record = TagWriteRecord(UUID.randomUUID().toString(), uri.toString(), snapshot.sourceDigest, resultDigest, false)
                journal.write(record)
                check(original.renameTo(backup))
                var touched = false
                try {
                    check(uriDigest(uri) == snapshot.sourceDigest) { "Track changed before writing" }
                    checkPlayback()
                    journal.write(record.copy(writing = true))
                    writeTo(uri, working) { touched = true }
                    check(uriDigest(uri) == resultDigest)
                    val modified = resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getLong(0) else 0L } ?: 0L
                    publish(working.length(), modified, embedded)
                } catch (error: Exception) {
                    if (touched) {
                        try {
                            val current = uriDigest(uri)
                            if (current != snapshot.sourceDigest) {
                                // An unrecognized file could include an external edit. Preserve it for explicit recovery.
                                check(current == resultDigest && backup.digest() == snapshot.sourceDigest)
                                writeTo(uri, backup) {}
                            }
                            check(uriDigest(uri) == snapshot.sourceDigest)
                        } catch (restoreError: Exception) {
                            error.addSuppressed(restoreError)
                            throw TagStudioException(R.string.studio_tag_recovery_failed, error)
                        }
                    }
                    if (backup.delete()) journal.clear()
                    throw error
                }
                if (backup.delete()) journal.clear()
            } }
            if (commit == null) writeBack() else commit(writeBack)
        } finally {
            original.delete()
            working.delete()
        }
    }

    private fun recoveryFile(uri: Uri, extension: String): File =
        File(context.filesDir, "tag-recovery/${UUID.nameUUIDFromBytes(uri.toString().toByteArray())}.$extension")

    private fun journal(backup: File) = StudioJournal(File(backup.path + ".json"), TagWriteRecord::class.java)

    fun recovery(uri: Uri): TagRecovery {
        val backup = recoveryFile(uri, extension(uri) ?: return TagRecovery.NONE)
        return try {
            val record = journal(backup).read()
            if (record == null && !backup.exists()) return TagRecovery.NONE
            val current = uriDigest(uri)
            if (record == null) {
                if (current == backup.digest()) TagRecovery.RECONCILE else TagRecovery.UNAVAILABLE
            } else if (record.uri != uri.toString()) {
                TagRecovery.UNAVAILABLE
            } else if (current == record.original || current == record.edited) {
                TagRecovery.RECONCILE
            } else if (record.writing && backup.isFile && backup.digest() == record.original) {
                TagRecovery.RESTORE
            } else {
                TagRecovery.UNAVAILABLE
            }
        } catch (_: Exception) {
            TagRecovery.UNAVAILABLE
        }
    }

    suspend fun recover(uri: Uri, restore: Boolean, checkPlayback: suspend () -> Unit,
        publish: suspend (Long, Long, String?) -> Unit) = withContext(NonCancellable) {
        val extension = extension(uri) ?: throw TagStudioException(R.string.studio_tag_unsupported)
        val backup = recoveryFile(uri, extension)
        val journal = journal(backup)
        val record = journal.read()
        val current = uriDigest(uri)
        val snapshot = File.createTempFile("tag-reconcile-", ".$extension", context.cacheDir)
        try {
            if (restore) {
                check(recovery(uri) == TagRecovery.RESTORE && record != null)
                checkPlayback()
                // Preserve an external edit or the interrupted data before an explicit restore.
                val displaced = File(backup.parentFile, "${backup.name}.${record.id}.$current.displaced")
                if (!displaced.isFile || displaced.digest() != current) {
                    copyFrom(uri, displaced)
                    check(displaced.digest() == current)
                }
                check(uriDigest(uri) == current && backup.digest() == record.original)
                checkPlayback()
                writeTo(uri, backup) {}
                check(uriDigest(uri) == record.original)
            } else {
                check(recovery(uri) == TagRecovery.RECONCILE)
            }
            copyFrom(uri, snapshot)
            val expected = if (restore) checkNotNull(record).original else current
            check(snapshot.digest() == expected && uriDigest(uri) == expected)
            TagOptionSingleton.getInstance().isAndroid = true
            val tag = readTagFile(snapshot).tag
            check(audioSignature(snapshot).isNotBlank())
            val modified = resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
                ?.use { if (it.moveToFirst()) it.getLong(0) else 0L } ?: 0L
            publish(snapshot.length(), modified, tag?.getFirst(FieldKey.LYRICS)?.ifEmpty { null })
            if (!backup.exists() || backup.delete()) journal.clear()
        } finally {
            snapshot.delete()
        }
    }

    fun exportRecovery(uri: Uri, destination: Uri) {
        val source = recoveryFile(uri, extension(uri) ?: error("Unsupported format"))
        check(source.isFile && destination != uri)
        requireNotNull(resolver.openOutputStream(destination, "wt")).use { output ->
            source.inputStream().use { it.copyTo(output) }
        }
    }

    private fun copyFrom(uri: Uri, file: File) {
        requireNotNull(resolver.openInputStream(uri)).use { input -> file.outputStream().use { input.copyTo(it) } }
    }

    private fun writeTo(uri: Uri, source: File, onTouched: () -> Unit) {
        val descriptor = requireNotNull(resolver.openFileDescriptor(uri, "rw"))
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
            val fd = descriptor.fileDescriptor
            check(OsConstants.S_ISREG(Os.fstat(fd).st_mode))
            source.inputStream().use { input ->
                onTouched()
                input.copyTo(output)
                Os.ftruncate(fd, source.length())
                fd.sync()
            }
        }
    }

    private fun readTagFile(file: File): org.jaudiotagger.audio.AudioFile {
        if (file.extension == "ogg") {
            val vorbis = java.io.DataInputStream(file.inputStream().buffered()).use { input ->
                val header = ByteArray(27)
                input.readFully(header)
                val lacing = ByteArray(header[26].toInt() and 0xff)
                input.readFully(lacing)
                val packet = ByteArray(7)
                input.readFully(packet)
                String(header, 0, 4, Charsets.US_ASCII) == "OggS" && packet[0] == 1.toByte() &&
                    String(packet, 1, 6, Charsets.US_ASCII) == "vorbis"
            }
            if (!vorbis) {
                throw TagStudioException(R.string.studio_tag_unsupported)
            }
        }
        return AudioFileIO.read(file)
    }

    private fun replaceFrontCover(tag: Tag, cover: Cover?) {
        val other = tag.artworkList.filterNot(::isFrontCover)
        tag.deleteArtworkField()
        if (cover != null) {
            val art = ArtworkFactory.getNew()
            art.binaryData = cover.bytes
            art.mimeType = cover.mime
            art.pictureType = FRONT_COVER
            art.description = ""
            art.width = cover.width
            art.height = cover.height
            tag.addField(art.withAndroidDimensions())
        }
        other.forEach { tag.addField(it.withAndroidDimensions()) }
    }

    private fun isFrontCover(artwork: Artwork): Boolean =
        artwork.pictureType <= 0 || artwork.pictureType == FRONT_COVER

    // FLAC and Vorbis writers ask Artwork to read image bounds. AndroidArtwork leaves this method unsupported.
    private fun Artwork.withAndroidDimensions(): Artwork = object : Artwork by this {
        override fun setImageFromData(): Boolean {
            if (width > 0 && height > 0) return true
            val bytes = binaryData ?: return false
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
            width = bounds.outWidth
            height = bounds.outHeight
            return true
        }
    }

    private data class Cover(val bytes: ByteArray, val mime: String, val width: Int, val height: Int)

    private fun image(uri: Uri): Cover {
        val maxBytes = 8 * 1024 * 1024
        val output = java.io.ByteArrayOutputStream()
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > maxBytes) throw TagStudioException(R.string.studio_artwork_invalid)
                output.write(buffer, 0, count)
            }
        }
        val bytes = output.toByteArray()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val mime = bounds.outMimeType
        if (mime !in listOf("image/jpeg", "image/png") || bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) {
            throw TagStudioException(R.string.studio_artwork_invalid)
        }
        return Cover(bytes, requireNotNull(mime), bounds.outWidth, bounds.outHeight)
    }

    private fun uriDigest(uri: Uri): String = requireNotNull(resolver.openInputStream(uri)).use { it.digest() }

    private fun File.digest(): String = inputStream().use { it.digest() }

    private fun InputStream.digest(): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(64 * 1024)
        while (true) {
            val read = read(bytes)
            if (read < 0) break
            sha.update(bytes, 0, read)
        }
        return sha.digest().toHexString()
    }

    /** Compare the compressed audio packets, codec configuration, and track parameters. */
    private fun audioSignature(file: File): String {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            check(extractor.trackCount == 1)
            val format = extractor.getTrackFormat(0)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            check(mime.startsWith("audio/"))
            val sha = MessageDigest.getInstance("SHA-256")
            sha.update(mime.toByteArray())
            for (key in listOf(MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT, MediaFormat.KEY_DURATION)) {
                check(format.containsKey(key))
                val value = if (key == MediaFormat.KEY_DURATION) format.getLong(key) else format.getInteger(key).toLong()
                sha.update(ByteBuffer.allocate(8).putLong(value).array())
            }
            for (index in 0..2) format.getByteBuffer("csd-$index")?.let { sha.update(it.duplicate()) }
            extractor.selectTrack(0)
            var count = 0L
            var buffer = ByteBuffer.allocate(64 * 1024)
            val packet = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
            while (extractor.sampleSize >= 0) {
                val size = extractor.sampleSize
                check(size <= 8 * 1024 * 1024)
                if (size > buffer.capacity()) buffer = ByteBuffer.allocate(size.toInt())
                buffer.clear()
                val read = extractor.readSampleData(buffer, 0)
                check(read >= 0)
                packet.clear()
                packet.putInt(read).putLong(extractor.sampleTime)
                sha.update(packet.array())
                buffer.position(0)
                buffer.limit(read)
                sha.update(buffer)
                count++
                if (!extractor.advance()) break
            }
            check(count > 0)
            return sha.digest().toHexString()
        } finally { extractor.release() }
    }

    private companion object {
        val supportedExtensions = setOf("mp3", "flac", "m4a", "ogg")
        const val FRONT_COVER = 3
    }
}
