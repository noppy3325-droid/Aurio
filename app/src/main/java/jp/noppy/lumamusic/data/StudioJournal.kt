package jp.noppy.lumamusic.data

import android.util.AtomicFile
import com.google.gson.Gson
import java.io.File
import java.io.FileNotFoundException

internal class StudioJournal<T>(path: File, private val type: Class<T>) {
    private val file = AtomicFile(path)
    private val gson = Gson()

    fun read(): T? {
        val input = try { file.openRead() } catch (missing: FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            return null
        }
        return input.bufferedReader().use { checkNotNull(gson.fromJson(it, type)) }
    }

    fun write(value: T) {
        val output = file.startWrite()
        try {
            output.write(gson.toJson(value).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    fun clear() = file.delete()
}
