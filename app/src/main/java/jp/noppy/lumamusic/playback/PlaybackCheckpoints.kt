package jp.noppy.lumamusic.playback

import jp.noppy.lumamusic.data.PlaybackSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal class PlaybackCheckpoints(save: suspend (PlaybackSnapshot) -> Unit) {
    private data class Request(val value: PlaybackSnapshot?, val completion: CompletableDeferred<Boolean>?)
    private val requests = ArrayDeque<Request>()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (signal in wake) {
                while (true) {
                    val request = synchronized(requests) { requests.removeFirstOrNull() } ?: break
                    try {
                        request.value?.let { save(it) }
                        request.completion?.complete(true)
                    } catch (cancelled: CancellationException) {
                        request.completion?.cancel(cancelled)
                        throw cancelled
                    } catch (failure: Exception) {
                        android.util.Log.w("PlaybackCheckpoints", "Could not save playback state", failure)
                        request.completion?.complete(false)
                    }
                }
            }
        }
    }

    fun enqueue(value: PlaybackSnapshot) {
        add(Request(value, null))
    }

    fun submit(value: PlaybackSnapshot? = null): CompletableDeferred<Boolean> =
        CompletableDeferred<Boolean>().also { add(Request(value, it)) }

    private fun add(request: Request) {
        synchronized(requests) {
            val previous = requests.lastOrNull()
            if (request.completion == null && previous != null && previous.completion == null) requests.removeLast()
            requests.addLast(request)
        }
        wake.trySend(Unit).getOrThrow()
    }
}
