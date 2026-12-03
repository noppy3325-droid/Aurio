package jp.noppy.lumamusic.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import jp.noppy.lumamusic.R
import jp.noppy.lumamusic.core.readEmbeddedTags
import jp.noppy.lumamusic.localizedText
import jp.noppy.lumamusic.playback.PlaybackFileAccess
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Times are wall-clock milliseconds; metadataMs sums the two worker durations. */
data class ScanMetrics(val enumerationMs: Long = 0, val metadataMs: Long = 0, val artworkMs: Long = 0, val dbMs: Long = 0, val firstPublishedMs: Long? = null, val totalMs: Long = 0, val parsed: Int = 0, val cached: Int = 0, val queries: Int = 0, val filteringMs: Long = 0)
data class ScanState(val running: Boolean = false, val count: Int = 0, val message: String? = null, val stage: String = "IDLE", val status: String = "IDLE", val metadataDone: Int = 0, val metrics: ScanMetrics = ScanMetrics())

class LibraryRepository internal constructor(
    private val context: Context,
    private val db: LibraryDatabase,
    private val playbackFiles: PlaybackFileAccess = PlaybackFileAccess(),
) {
    val dao = db.library()
    val tracks = dao.tracks()
    val folders = dao.folders()
    val userTracks = dao.userTracks()
    val playlists = dao.playlists()
    val entries = dao.entries()
    internal val tagStudio = TagStudioStore(context)
    private val scanMutex = Mutex()
    private val detailLocks = ConcurrentHashMap<String, Mutex>()
    private val tagEdits = ConcurrentHashMap<String, Mutex>()
    private val detailSlots = Semaphore(2)
    private val mutableScan = MutableStateFlow(ScanState())
    val scan = mutableScan.asStateFlow()
    @Volatile private var scanJob: Job? = null
    private val extensions = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
    private fun lock(uri: String) = detailLocks.getOrPut(uri) { Mutex() }
    private data class Node(val uri: String, val name: String, val mime: String, val size: Long, val modified: Long)
    private data class Inventory(val folder: MusicFolder, val found: Set<String>, val error: String?, val sidecars: Set<String>)

    suspend fun addFolder(uri: Uri) = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
            try { resolver.takePersistableUriPermission(uri, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            catch (_: SecurityException) { resolver.takePersistableUriPermission(uri, read) }
            val root = DocumentFile.fromTreeUri(context, uri) ?: error(context.localizedText(R.string.folder_open_failed))
            scanMutex.withLock { dao.folder(MusicFolder(uri.toString(), root.name ?: "音楽フォルダー")) }
            rescan()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            mutableScan.value = ScanState(message = context.localizedText(R.string.folder_add_failed), status = "PARTIAL_FAILURE")
        }
    }

    fun cancelScan() { scanJob?.cancel(CancellationException("スキャンをキャンセルしました")) }
    suspend fun removeFolder(folder: MusicFolder) = withContext(Dispatchers.IO) {
        cancelScan()
        scanMutex.withLock {
            db.withTransaction { dao.deleteAnalysisForFolder(folder.uri); dao.clearRefs(folder.uri); dao.deleteFolder(folder.uri) }
            val uri = Uri.parse(folder.uri)
            val resolver = context.contentResolver
            resolver.persistedUriPermissions.firstOrNull { it.uri == uri }?.let { grant ->
                val flags = (if (grant.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if (grant.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                if (flags != 0) runCatching { resolver.releasePersistableUriPermission(uri, flags) }
            }
        }
    }

    /** Coalesces duplicate requests. Committed discovery batches survive cancellation. */
    suspend fun rescan(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (!scanMutex.tryLock()) return@withContext
        val began = SystemClock.elapsedRealtime()
        val enumTime = AtomicLong(); val dbTime = AtomicLong(); val tagTime = AtomicLong(); val filterTime = AtomicLong(); val first = AtomicLong(-1)
        val failures = java.util.Collections.synchronizedList(mutableListOf<String>())
        val failedUris = ConcurrentHashMap.newKeySet<String>()
        var queryCount = 0; var parsed = 0; var cached = 0
        scanJob = currentCoroutineContext()[Job]
        mutableScan.value = ScanState(true, stage = "DISCOVERY", status = "RUNNING")
        try {
            val previous = dao.trackList().associateBy { it.uri }
            val discovered = mutableSetOf<String>()
            val inventory = mutableListOf<Inventory>()
            val pendingLyrics = mutableMapOf<String, String?>()
            coroutineScope {
                // Only light row objects queue here. Slow tag readers must never stall discovery.
                val work = Channel<Track>(Channel.UNLIMITED)
                val workers = List(2) {
                    launch(Dispatchers.IO) {
                        for (item in work) {
                            ensureActive()
                            val start = SystemClock.elapsedRealtime()
                            try {
                                lock(item.uri).withLock {
                                    val current = dao.track(item.uri) ?: return@withLock
                                    if (current.modified != item.modified || current.size != item.size) return@withLock
                                    val enriched = readBasic(current)
                                    val write = SystemClock.elapsedRealtime()
                                    dao.upsertTracks(listOf(enriched))
                                    dbTime.addAndGet(SystemClock.elapsedRealtime() - write)
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                failedUris.add(item.uri)
                                failures.add("${item.title}: ${e.localizedMessage}")
                                lock(item.uri).withLock {
                                    dao.track(item.uri)?.let { current -> if (current.modified == item.modified && current.size == item.size) dao.upsertTracks(listOf(current.copy(metadataState = "FAILED"))) }
                                }
                            } finally {
                                tagTime.addAndGet(SystemClock.elapsedRealtime() - start)
                                mutableScan.update { it.copy(metadataDone = it.metadataDone + 1) }
                            }
                        }
                    }
                }
                try {
                    for (folder in dao.folderList()) {
                        val found = mutableSetOf<String>()
                        val sidecars = mutableSetOf<String>()
                        var folderError: String? = null
                        try {
                            val tree = Uri.parse(folder.uri)
                            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                            val pending = ArrayDeque<Uri>().apply { add(root) }
                            val visited = mutableSetOf<String>()
                            while (pending.isNotEmpty()) {
                                ensureActive()
                                val directory = pending.removeFirst()
                                if (!visited.add(directory.toString())) continue
                                queryCount++
                                val lyrics = mutableMapOf<String, String>()
                                val audioNames = mutableMapOf<String, String>()
                                val batch = mutableListOf<Track>()
                                val refs = mutableListOf<TrackFolder>()
                                val parse = mutableListOf<Track>()
                                suspend fun publish() {
                                    if (refs.isEmpty()) return
                                    val write = SystemClock.elapsedRealtime()
                                    db.withTransaction { if (batch.isNotEmpty()) dao.upsertTracks(batch.toList()); dao.refs(refs.toList()) }
                                    dbTime.addAndGet(SystemClock.elapsedRealtime() - write)
                                    first.compareAndSet(-1, SystemClock.elapsedRealtime() - began)
                                    mutableScan.update { it.copy(count = discovered.size, stage = "DISCOVERY") }
                                    for (track in parse) work.send(track)
                                    batch.clear(); refs.clear(); parse.clear()
                                }
                                eachChild(directory, enumTime) { file ->
                                    ensureActive()
                                    // macOS AppleDouble metadata inherits the music extension but is not audio.
                                    if (file.name.startsWith("._")) { sidecars.add(file.uri); return@eachChild }
                                    val classification = SystemClock.elapsedRealtime()
                                    val isDirectory = file.mime == DocumentsContract.Document.MIME_TYPE_DIR
                                    val isAudio = !isDirectory && file.name.substringAfterLast('.', "").lowercase() in extensions
                                    filterTime.addAndGet(SystemClock.elapsedRealtime() - classification)
                                    if (isDirectory) { pending.add(Uri.parse(file.uri)); return@eachChild }
                                    val stem = file.name.substringBeforeLast('.').lowercase()
                                    if (file.name.endsWith(".lrc", true)) lyrics[stem] = file.uri
                                    if (!isAudio) return@eachChild
                                    audioNames[file.uri] = stem
                                    found.add(file.uri)
                                    refs.add(TrackFolder(file.uri, folder.uri))
                                    if (discovered.add(file.uri)) {
                                        val old = previous[file.uri]
                                        val unchanged = !force && old != null && old.metadataState == "READY" && file.modified > 0 && file.size > 0 && old.modified == file.modified && old.size == file.size
                                        if (unchanged) {
                                            cached++
                                        } else {
                                            val provisional = (old ?: Track(file.uri, file.name.substringBeforeLast('.'))).copy(
                                                modified = file.modified, size = file.size,
                                                mime = file.mime, sampleRate = null, bitDepth = null, channels = null,
                                                metadataState = "PENDING", detailState = "PENDING", artwork = null, artworkThumbnail = null, embeddedLyrics = null,
                                            )
                                            batch.add(provisional); parse.add(provisional); parsed++
                                        }
                                    }
                                    if (refs.size >= 16) publish()
                                }
                                publish()
                                // Opaque SAF document IDs cannot be guessed from a .lrc filename.
                                audioNames.forEach { (uri, stem) -> if (previous[uri]?.externalLyrics != lyrics[stem]) pendingLyrics[uri] = lyrics[stem] }
                            }
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            folderError = if (e is SecurityException) context.localizedText(R.string.folder_access_denied) else e.localizedMessage ?: context.localizedText(R.string.folder_read_failed)
                            failures.add("${folder.name}: $folderError")
                        }
                        inventory.add(Inventory(folder, found, folderError, sidecars))
                    }
                } finally { work.close() }
                mutableScan.update { it.copy(stage = "METADATA") }
                workers.joinAll()
            }
            if (pendingLyrics.isNotEmpty()) {
                val started = SystemClock.elapsedRealtime()
                db.withTransaction { pendingLyrics.forEach { (uri, lyrics) -> dao.externalLyrics(uri, lyrics) } }
                dbTime.addAndGet(SystemClock.elapsedRealtime() - started)
            }
            // Remove references only after a complete traversal, and only after a second explicit missing-file check.
            for ((folder, found, enumerationError, sidecars) in inventory) {
                // Remove only library references to conclusively identified metadata files.
                // The source files and user-edited metadata are retained.
                if (sidecars.isNotEmpty()) db.withTransaction { sidecars.forEach { dao.removeRef(folder.uri, it) } }
                val partial = enumerationError ?: if (found.any { it in failedUris }) context.localizedText(R.string.folder_tag_failed) else null
                if (partial == null) {
                    val removed = dao.refsForFolder(folder.uri).filter { it.trackUri !in found }
                    val missing = removed.filter { confirmedMissing(it.trackUri) }
                    db.withTransaction { missing.forEach { dao.removeRef(folder.uri, it.trackUri) }; dao.folder(folder.copy(error = null)) }
                } else dao.folder(folder.copy(error = partial))
            }
        } catch (e: CancellationException) {
            mutableScan.update { it.copy(status = "CANCELLED", message = context.localizedText(R.string.folder_scan_cancelled)) }
            throw e
        } catch (e: Exception) {
            failures.add(e.localizedMessage ?: context.localizedText(R.string.folder_scan_failed))
            Log.w("LumaScan", "Scan failed", e)
        } finally {
            val metrics = ScanMetrics(enumTime.get(), tagTime.get(), mutableScan.value.metrics.artworkMs, dbTime.get(), first.get().takeIf { it >= 0 }, SystemClock.elapsedRealtime() - began, parsed, cached, queryCount, filterTime.get())
            val cancelled = !currentCoroutineContext().isActive
            val messages = synchronized(failures) { failures.take(12).joinToString("\n").takeIf { it.isNotBlank() } }
            mutableScan.update { it.copy(running = false, stage = "IDLE", status = if (cancelled) "CANCELLED" else if (messages != null) "PARTIAL_FAILURE" else "COMPLETE", message = messages ?: it.message.takeIf { cancelled }, metrics = metrics) }
            Log.i("LumaScan", "scan=$metrics status=${mutableScan.value.status}")
            scanJob = null; scanMutex.unlock()
        }
    }

    private suspend fun eachChild(directory: Uri, timing: AtomicLong, visit: suspend (Node) -> Unit) {
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(directory, DocumentsContract.getDocumentId(directory))
        val queryStarted = SystemClock.elapsedRealtime()
        val cursor = context.contentResolver.query(uri, columns, null, null, null) ?: error(context.localizedText(R.string.folder_list_failed))
        timing.addAndGet(SystemClock.elapsedRealtime() - queryStarted)
        cursor.use {
            while (true) {
                val started = SystemClock.elapsedRealtime()
                if (!cursor.moveToNext()) { timing.addAndGet(SystemClock.elapsedRealtime() - started); break }
                val id = cursor.getString(0) ?: continue
                val node = Node(DocumentsContract.buildDocumentUriUsingTree(directory, id).toString(), cursor.getString(1) ?: id.substringAfterLast('/'), cursor.getString(2).orEmpty(), if (cursor.isNull(3)) 0 else cursor.getLong(3), if (cursor.isNull(4)) 0 else cursor.getLong(4))
                timing.addAndGet(SystemClock.elapsedRealtime() - started)
                visit(node)
            }
        }
    }
    private fun confirmedMissing(uri: String): Boolean = try {
        context.contentResolver.query(Uri.parse(uri), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { !it.moveToFirst() } ?: false
    } catch (_: java.io.FileNotFoundException) { true } catch (_: Exception) { false }

    private fun readBasic(track: Track): Track {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(track.uri))
            fun tag(key: Int) = retriever.extractMetadata(key)?.takeIf { it.isNotBlank() }
            return track.copy(title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: track.title,
                artist = tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "不明なアーティスト", album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM) ?: "不明なアルバム",
                albumArtist = tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty(), genre = tag(MediaMetadataRetriever.METADATA_KEY_GENRE).orEmpty(), year = tag(MediaMetadataRetriever.METADATA_KEY_YEAR).orEmpty(),
                trackNumber = tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.toIntOrNull() ?: 0,
                discNumber = tag(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)?.substringBefore('/')?.toIntOrNull() ?: 0,
                duration = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0, mime = tag(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: track.mime, metadataState = "READY")
        } finally { retriever.release() }
    }

    /** Stage C is called only for a visible/playing track or an explicit lyrics request. */
    suspend fun ensureDetails(uri: String): Track? = withContext(Dispatchers.IO) {
        detailSlots.withPermit { lock(uri).withLock {
            val track = dao.track(uri) ?: return@withLock null
            val cachedArtExists = listOfNotNull(track.artwork, track.artworkThumbnail).all { runCatching { File(Uri.parse(it).path.orEmpty()).exists() }.getOrDefault(false) }
            if ((track.detailState == "READY" && cachedArtExists) || track.detailState == "FAILED") return@withLock track
            val started = SystemClock.elapsedRealtime()
            var artworkElapsed = 0L
            try {
                val retriever = MediaMetadataRetriever()
                var art: String? = null; var thumbnail: String? = null
                try {
                    retriever.setDataSource(context, Uri.parse(uri))
                    retriever.embeddedPicture?.let { bytes ->
                        val key = "${UUID.nameUUIDFromBytes(uri.toByteArray())}-${UUID.nameUUIDFromBytes(bytes)}"
                        val full = File(context.cacheDir, "art/$key.image"); full.parentFile?.mkdirs()
                        if (!full.exists()) full.writeBytes(bytes)
                        val thumb = File(context.cacheDir, "art/$key.jpg")
                        if (!thumb.exists()) {
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                            var sample = 1; while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1024) sample *= 2
                            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                            if (bitmap != null) try { val ratio = minOf(1f, 512f / maxOf(bitmap.width, bitmap.height)); val scaled = if (ratio < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1), (bitmap.height * ratio).toInt().coerceAtLeast(1), true) else bitmap
                                try { thumb.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) } } finally { if (scaled !== bitmap) scaled.recycle() }
                            } finally { bitmap.recycle() }
                        }
                        art = Uri.fromFile(full).toString(); thumbnail = thumb.takeIf(File::exists)?.let { Uri.fromFile(it).toString() }
                    }
                } finally { retriever.release(); artworkElapsed = SystemClock.elapsedRealtime() - started }
                val tagInfo = context.contentResolver.openInputStream(Uri.parse(uri))?.use { input ->
                    val prefix = java.io.ByteArrayOutputStream(); val header = ByteArray(12); var length = 0
                    while (length < header.size) { val count = input.read(header, length, header.size - length); if (count <= 0) break; length += count }
                    val signature = String(header, 0, length, Charsets.ISO_8859_1)
                    if (!signature.startsWith("ID3") && !signature.startsWith("fLaC") && !signature.startsWith("OggS")) return@use readEmbeddedTags(byteArrayOf())
                    prefix.write(header, 0, length); val buffer = ByteArray(8192); var remaining = 2 * 1024 * 1024 - length
                    while (remaining > 0) { val count = input.read(buffer, 0, minOf(buffer.size, remaining)); if (count <= 0) break; prefix.write(buffer, 0, count); remaining -= count }
                    readEmbeddedTags(prefix.toByteArray())
                }
                var rate: Int? = null; var channels: Int? = null; var bits = tagInfo?.bitDepth; var mime: String? = null
                val extractor = MediaExtractor()
                try { extractor.setDataSource(context, Uri.parse(uri), null); for (i in 0 until extractor.trackCount) { val format = extractor.getTrackFormat(i); if (format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") != true) continue
                    mime = format.getString(MediaFormat.KEY_MIME); if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).takeIf { it > 0 }; if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).takeIf { it > 0 }
                    if (format.containsKey("bits-per-sample")) bits = format.getInteger("bits-per-sample").takeIf { it > 0 }
                    if (bits == null && mime == "audio/raw" && format.containsKey(MediaFormat.KEY_PCM_ENCODING)) bits = when (format.getInteger(MediaFormat.KEY_PCM_ENCODING)) { 2 -> 16; 3 -> 8; 21 -> 24; 22, 4 -> 32; else -> null }; break
                } } catch (e: Exception) { if (e is CancellationException) throw e; Log.w("LumaScan", "Technical format unavailable for $uri", e) } finally { extractor.release() }
                dao.details(uri, track.modified, track.size, art, thumbnail, tagInfo?.lyrics ?: track.embeddedLyrics, bits, rate, channels, mime, "READY")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w("LumaScan", "Stage C failed for $uri", e)
                dao.details(uri, track.modified, track.size, track.artwork, track.artworkThumbnail, track.embeddedLyrics, track.bitDepth, track.sampleRate, track.channels, track.mime, "FAILED")
                mutableScan.update { it.copy(message = context.localizedText(R.string.folder_details_failed, track.title)) }
            } finally { val elapsed = SystemClock.elapsedRealtime() - started; mutableScan.update { it.copy(metrics = it.metrics.copy(artworkMs = it.metrics.artworkMs + artworkElapsed)) }; Log.i("LumaScan", "stageC_ms=$elapsed artwork_ms=$artworkElapsed uri=$uri") }
            dao.track(uri)
        } }
    }
    suspend fun ensureArtwork(uri: String): Track? = ensureDetails(uri)

    internal suspend fun saveTrackTags(
        track: Track, snapshot: TagSnapshot, values: Map<org.jaudiotagger.tag.FieldKey, String>,
        artwork: TagArtworkEdit,
    ) = withContext(Dispatchers.IO) {
        tagEdits.getOrPut(track.uri) { Mutex() }.withLock {
            val uri = Uri.parse(track.uri)
            tagStudio.write(uri, snapshot, values, artwork,
                publish = { length, modified, embedded -> publishTags(track.uri, length, modified, embedded) },
                commit = { operation ->
                    scanMutex.withLock { lock(track.uri).withLock { playbackFiles.withWriteAccess(uri, operation) } }
                },
            )
        }
        ensureDetails(track.uri)
    }

    internal suspend fun recoverTrackTags(track: Track, restore: Boolean) =
        withContext(Dispatchers.IO) {
            tagEdits.getOrPut(track.uri) { Mutex() }.withLock {
                scanMutex.withLock {
                    lock(track.uri).withLock {
                        val uri = Uri.parse(track.uri)
                        tagStudio.recover(uri, restore, commit = { operation ->
                            playbackFiles.withWriteAccess(uri, operation)
                        }) { length, modified, embedded ->
                            publishTags(track.uri, length, modified, embedded)
                        }
                    }
                }
            }
            ensureDetails(track.uri)
        }

    private suspend fun publishTags(uri: String, length: Long, modified: Long, embedded: String?) {
        val current = requireNotNull(dao.track(uri))
        val fileName = DocumentsContract.getDocumentId(Uri.parse(uri)).substringAfterLast('/').substringAfter(':').substringBeforeLast('.')
        val updated = readBasic(current.copy(title = fileName)).copy(
            size = length, modified = modified, detailState = "PENDING", embeddedLyrics = embedded,
        )
        dao.upsertTracks(listOf(updated))
    }

    internal suspend fun verifySavedLyrics(uri: String, text: String) = withContext(Dispatchers.IO) {
        check(dao.userTrack(uri)?.lyrics == text)
    }

    suspend fun toggleFavorite(uri: String) = db.withTransaction { val previous = dao.userTrack(uri) ?: UserTrack(uri); dao.userTrack(previous.copy(favorite = !previous.favorite)) }
    suspend fun saveLyrics(uri: String, text: String) = db.withTransaction { val previous = dao.userTrack(uri) ?: UserTrack(uri); dao.userTrack(previous.copy(lyrics = text)) }

    internal suspend fun embeddedLyrics(track: Track): String = withContext(Dispatchers.IO) {
        val detailed = ensureDetails(track.uri) ?: track
        detailed.embeddedLyrics?.let { return@withContext it }
        val uri = Uri.parse(track.uri)
        if (tagStudio.extension(uri) == null) return@withContext ""
        tagStudio.read(uri).values[org.jaudiotagger.tag.FieldKey.LYRICS].orEmpty()
    }

    internal suspend fun lyricsSidecarExists(track: Track): Boolean = withContext(Dispatchers.IO) {
        lyricsSidecarVersion(track) != null
    }

    internal suspend fun lyricsSidecarVersion(track: Track): String? = withContext(Dispatchers.IO) {
        val (parent, name) = lyricsSidecarLocation(track)
        findLyricsSidecar(parent, name)?.let { sidecarDigest(Uri.parse(it.uri)) }
    }

    private data class SidecarWrite(
        val trackUri: String, val target: String, val staged: String, val backup: String,
        val original: String?, val next: String, val stage: String,
        val stagedUri: String? = null, val backupUri: String? = null, val targetUri: String? = null,
    )

    private fun sidecarJournal(parent: Uri, name: String): StudioJournal<SidecarWrite> {
        val location = "${parent.authority}/${DocumentsContract.getDocumentId(parent)}"
        val key = UUID.nameUUIDFromBytes("$location/${name.lowercase(java.util.Locale.ROOT)}".toByteArray())
        return StudioJournal(File(context.filesDir, "lrc-recovery/$key.json"), SidecarWrite::class.java)
    }

    internal suspend fun sidecarRecovery(track: Track): String? = withContext(Dispatchers.IO) {
        if (!DocumentsContract.isTreeUri(Uri.parse(track.uri)) ||
            Uri.parse(track.uri).authority != "com.android.externalstorage.documents") return@withContext null
        val (parent, name) = lyricsSidecarLocation(track)
        val record = sidecarJournal(parent, name).read() ?: return@withContext null
        record.backupUri ?: findLyricsSidecar(parent, record.backup)?.uri ?: record.backup
    }

    internal suspend fun retryLyricsSidecar(track: Track) = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            val (parent, name) = lyricsSidecarLocation(track)
            val journal = sidecarJournal(parent, name)
            val record = journal.read() ?: return@withLock
            withContext(NonCancellable) { settleSidecar(parent, record, journal) }
        }
    }

    internal suspend fun saveLyricsBesideTrack(track: Track, text: String, overwrite: Boolean) =
        saveLyricsBesideTrack(track, text, overwrite, if (overwrite) lyricsSidecarVersion(track) else null)

    internal suspend fun saveLyricsBesideTrack(track: Track, text: String, overwrite: Boolean,
        expectedDigest: String?,
        beforePublish: () -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            val (parent, name) = lyricsSidecarLocation(track)
            val journal = sidecarJournal(parent, name)
            check(journal.read() == null) { "LRC recovery is pending" }
            val existing = findLyricsSidecar(parent, name)
            val original = existing?.let { sidecarDigest(Uri.parse(it.uri)) }
            check(original == expectedDigest && (existing == null || overwrite)) { "The original LRC changed" }
            val resolver = context.contentResolver
            val suffix = UUID.randomUUID().toString()
            withContext(NonCancellable) {
                val bytes = text.toByteArray(Charsets.UTF_8)
                var record = SidecarWrite(track.uri, existing?.name ?: name, "Aurio-$suffix.tmp",
                    "$name.backup-$suffix", original, sha256(bytes.inputStream()), "staging", targetUri = existing?.uri)
                journal.write(record)
                try {
                    val staged = requireNotNull(DocumentsContract.createDocument(resolver, parent, "application/octet-stream", record.staged))
                    record = record.copy(stagedUri = staged.toString())
                    journal.write(record)
                    requireNotNull(resolver.openOutputStream(staged, "wt")).use { it.write(bytes) }
                    check(sidecarDigest(staged) == record.next)
                    check(findLyricsSidecar(parent, record.target)?.let { sidecarDigest(Uri.parse(it.uri)) } == original)
                    record = record.copy(stage = "placing")
                    journal.write(record)
                    if (existing != null) {
                        val backup = requireNotNull(DocumentsContract.renameDocument(resolver, Uri.parse(existing.uri), record.backup))
                        record = record.copy(backupUri = backup.toString())
                        journal.write(record)
                        check(sidecarDigest(backup) == original)
                    }
                    check(findLyricsSidecar(parent, record.target) == null)
                    val result = requireNotNull(DocumentsContract.renameDocument(resolver, staged, record.target))
                    check(findLyricsSidecar(parent, record.target)?.uri == result.toString() && sidecarDigest(result) == record.next)
                    record = record.copy(stage = "publishing", targetUri = result.toString())
                    journal.write(record)
                    beforePublish()
                    publishSidecar(track.uri, result.toString(), text)
                } catch (error: Exception) {
                    try {
                        settleSidecar(parent, checkNotNull(journal.read()), journal)
                    } catch (recoveryError: Exception) {
                        error.addSuppressed(recoveryError)
                        throw TagStudioException(R.string.studio_sidecar_recovery, error)
                    }
                    throw error
                }
                settleSidecar(parent, record, journal)
            }
        }
    }

    private suspend fun settleSidecar(parent: Uri, record: SidecarWrite, journal: StudioJournal<SidecarWrite>) {
        val resolver = context.contentResolver
        val target = findLyricsSidecar(parent, record.target)
        val backup = findLyricsSidecar(parent, record.backup)
        val staged = findLyricsSidecar(parent, record.staged)
        val current = target?.let { sidecarDigest(Uri.parse(it.uri)) }
        val published = record.stage == "publishing" && target != null && current == record.next &&
            dao.track(record.trackUri)?.externalLyrics == target.uri &&
            dao.userTrack(record.trackUri)?.lyrics?.let { sha256(it.byteInputStream()) } == record.next
        if (!published) {
            check(current == null || current == record.original ||
                (record.stage != "staging" && current == record.next)) { "The target LRC changed" }
            if (record.original != null && current != record.original) {
                check(backup != null && sidecarDigest(Uri.parse(backup.uri)) == record.original)
                if (target != null) check(DocumentsContract.deleteDocument(resolver, Uri.parse(target.uri)))
                val restored = requireNotNull(DocumentsContract.renameDocument(resolver, Uri.parse(backup.uri), record.target))
                check(sidecarDigest(restored) == record.original)
                dao.externalLyrics(record.trackUri, restored.toString())
            } else if (record.original == null && target != null) {
                check(DocumentsContract.deleteDocument(resolver, Uri.parse(target.uri)))
            } else if (target != null && current == record.original) {
                dao.externalLyrics(record.trackUri, target.uri)
            }
        }
        // Look up the backup again. A successful rename may have changed its URI.
        findLyricsSidecar(parent, record.backup)?.let {
            check(sidecarDigest(Uri.parse(it.uri)) == record.original)
            check(DocumentsContract.deleteDocument(resolver, Uri.parse(it.uri)))
        }
        staged?.let { check(DocumentsContract.deleteDocument(resolver, Uri.parse(it.uri))) }
        journal.clear()
    }

    private suspend fun publishSidecar(track: String, uri: String, text: String) = db.withTransaction {
        dao.externalLyrics(track, uri)
        val previous = dao.userTrack(track) ?: UserTrack(track)
        dao.userTrack(previous.copy(lyrics = text))
    }

    private fun sidecarDigest(uri: Uri): String =
        requireNotNull(context.contentResolver.openInputStream(uri)).use(::sha256)

    private fun sha256(input: java.io.InputStream): String {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return hash.digest().toHexString()
            hash.update(buffer, 0, read)
        }
    }

    private fun lyricsSidecarLocation(track: Track): Pair<Uri, String> {
        val uri = Uri.parse(track.uri)
        require(uri.authority == "com.android.externalstorage.documents" && DocumentsContract.isTreeUri(uri))
        val id = DocumentsContract.getDocumentId(uri)
        val parentId = if ('/' in id) id.substringBeforeLast('/') else id.substringBefore(':') + ":"
        val stem = id.substringAfterLast('/').substringAfter(':').substringBeforeLast('.')
        return DocumentsContract.buildDocumentUriUsingTree(uri, parentId) to "$stem.lrc"
    }

    private suspend fun findLyricsSidecar(parent: Uri, name: String): Node? {
        var matched: Node? = null
        eachChild(parent, AtomicLong()) {
            if (it.name.equals(name, ignoreCase = true)) {
                check(it.mime != DocumentsContract.Document.MIME_TYPE_DIR && matched == null)
                matched = it
            }
        }
        return matched
    }
    suspend fun lyrics(track: Track): String = withContext(Dispatchers.IO) {
        dao.userTrack(track.uri)?.lyrics?.let { return@withContext it }
        val detailed = ensureDetails(track.uri) ?: track
        detailed.externalLyrics?.let { context.contentResolver.openInputStream(Uri.parse(it))?.bufferedReader()?.use { reader -> reader.readText() } } ?: detailed.embeddedLyrics.orEmpty()
    }
    suspend fun createPlaylist(name: String) { if (name.isNotBlank()) dao.playlist(MusicPlaylist(name = name.trim())) }
    suspend fun addToPlaylist(id: Long, uri: String) = db.withTransaction { dao.entries(listOf(PlaylistEntry(id, UUID.randomUUID().toString(), uri, dao.nextPosition(id)))) }
    suspend fun createPlaylistWithTrack(name: String, uri: String) = db.withTransaction {
        val title = name.trim()
        require(title.isNotEmpty())
        val id = dao.playlist(MusicPlaylist(name = title))
        dao.entries(listOf(PlaylistEntry(id, UUID.randomUUID().toString(), uri, 0)))
    }
    suspend fun savePlaylistEntries(id: Long, entries: List<PlaylistEntry>) = db.withTransaction { dao.clearPlaylist(id); dao.entries(entries.mapIndexed { i, entry -> entry.copy(position = i) }) }
}
