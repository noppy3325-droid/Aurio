package jp.noppy.lumamusic.data

import android.content.Context
import jp.noppy.lumamusic.core.LyricsDraft
import jp.noppy.lumamusic.core.LyricsTextEdit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal data class StudioSession(
    val track: String,
    val lyrics: LyricsDraft? = null,
    val lyricsMode: String? = null,
    val bulkText: String? = null,
    val pendingTimingEdit: LyricsTextEdit? = null,
    val lineInput: StudioLineInput? = null,
    val picker: String? = null,
    val exportText: String? = null,
    val tagSnapshot: TagSnapshot? = null,
    val tags: Map<String, String>? = null,
    val cover: String? = null,
    val removeCover: Boolean = false,
    val editingLyrics: Boolean = false,
)

internal data class StudioLineInput(val index: Int, val text: String, val stamp: String)

internal data class ActiveStudio(val id: String, val track: String, val lyrics: Boolean)

internal class StudioSessions(private val context: Context) {
    private val lock = Mutex()
    private val closed = mutableSetOf<String>()
    private val active = StudioJournal(File(context.filesDir, "studio-sessions/active.json"), ActiveStudio::class.java)

    suspend fun active(): ActiveStudio? = withContext(Dispatchers.IO) { lock.withLock { active.read() } }

    suspend fun activate(route: ActiveStudio) = withContext(Dispatchers.IO) {
        lock.withLock { if (route.id !in closed && active.read() != route) active.write(route) }
    }

    suspend fun read(id: String, track: String): StudioSession = withContext(Dispatchers.IO) {
        lock.withLock { readForTrack(sessionFile(id), track) }
    }

    suspend fun update(id: String, track: String, change: (StudioSession) -> StudioSession) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (id !in closed) {
                    val file = sessionFile(id)
                    val old = readForTrack(file, track)
                    val next = change(old)
                    if (old != next) file.write(next)
                }
            }
        }
    }

    suspend fun clear(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            closed += id
            if (active.read()?.id == id) active.clear()
            sessionFile(id).clear()
        }
    }

    private fun readForTrack(file: StudioJournal<StudioSession>, track: String): StudioSession {
        val session = file.read() ?: return StudioSession(track)
        check(session.track == track)
        return session
    }

    private fun sessionFile(id: String): StudioJournal<StudioSession> {
        val key = UUID.fromString(id)
        return StudioJournal(File(context.filesDir, "studio-sessions/$key.json"), StudioSession::class.java)
    }
}
