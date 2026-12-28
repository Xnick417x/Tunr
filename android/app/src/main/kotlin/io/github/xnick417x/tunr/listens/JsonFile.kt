package io.github.xnick417x.tunr.listens

import io.github.xnick417x.tunr.transfer.TrackJson
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.io.IOException

// A JSON file written whole: to a temporary file first, then moved over the old one.
class JsonFile(private val file: () -> File) {
    fun read(): JsonElement? = try {
        val f = file()
        if (f.exists()) TrackJson.read(f.readText()) else null
    } catch (_: IOException) {
        null
    }

    // A full disk only costs what wasn't saved.
    fun write(v: JsonElement) {
        runCatching {
            val f = file()
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(TrackJson.write(v))
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        }
    }
}
