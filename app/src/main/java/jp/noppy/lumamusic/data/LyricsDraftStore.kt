package jp.noppy.lumamusic.data

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.google.gson.Gson
import jp.noppy.lumamusic.core.LyricsDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal class LyricsDraftStore(private val context: Context) {
    private val gson = Gson()

    suspend fun load(uri: String): LyricsDraft? = withContext(Dispatchers.IO) {
        val file = draftFile(uri)
        try {
            file.openRead().bufferedReader().use { gson.fromJson(it, LyricsDraft::class.java) }
        } catch (_: java.io.FileNotFoundException) {
            null
        }
    }

    suspend fun save(uri: String, draft: LyricsDraft) = withContext(Dispatchers.IO) {
        val file = draftFile(uri)
        val output = file.startWrite()
        try {
            output.write(gson.toJson(draft).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    suspend fun delete(uri: String) = withContext(Dispatchers.IO) { draftFile(uri).delete() }

    suspend fun import(uri: Uri): String = withContext(Dispatchers.IO) {
        val content = requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val buffer = ByteArray(8192)
            val output = java.io.ByteArrayOutputStream()
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                require(output.size() + read <= MAX_LYRICS_BYTES)
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
        val charset = when {
            content.size >= 2 && content[0] == 0xff.toByte() && content[1] == 0xfe.toByte() -> Charsets.UTF_16
            content.size >= 2 && content[0] == 0xfe.toByte() && content[1] == 0xff.toByte() -> Charsets.UTF_16
            else -> Charsets.UTF_8
        }
        charset.newDecoder().decode(java.nio.ByteBuffer.wrap(content)).toString().removePrefix("\uFEFF")
    }

    suspend fun export(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
        }
    }

    private fun draftFile(uri: String): AtomicFile {
        val key = UUID.nameUUIDFromBytes(uri.toByteArray())
        return AtomicFile(File(context.filesDir, "lyrics-drafts/$key.json"))
    }
}

private const val MAX_LYRICS_BYTES = 1024 * 1024
