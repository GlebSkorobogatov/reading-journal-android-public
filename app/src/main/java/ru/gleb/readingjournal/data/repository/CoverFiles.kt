package ru.gleb.readingjournal.data.repository

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.UUID

private const val MaxBytes = 24 * 1024 * 1024
private val generated = Regex("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}\\.cover")

/** Bounded in-memory preview. The exact bytes seen by the user are kept only for the form visit. */
internal class PickedCover(val bytes: ByteArray, val preview: Bitmap)

internal class CoverFiles(private val directory: File) {
    private val images = Dispatchers.IO.limitedParallelism(2)

    suspend fun preview(resolver: ContentResolver, uri: Uri): PickedCover = withContext(images) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val bytes = checkNotNull(resolver.openInputStream(uri)).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                require(count > 0 && output.size() + count <= MaxBytes)
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        PickedCover(bytes, decodeSource(source, 1600))
    }

    fun prepare(bytes: ByteArray): String {
        require(bytes.size in 1..MaxBytes)
        check(directory.isDirectory || directory.mkdirs())
        val key = "${UUID.randomUUID()}.cover"
        val part = File(directory, "$key.part")
        val ready = File(directory, key)
        check(part.createNewFile())
        try {
            part.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
            check(part.length() == bytes.size.toLong())
            decodeFile(part, 640)
            check(!ready.exists() && part.renameTo(ready))
            return key
        } finally {
            part.delete()
        }
    }

    // Only application-generated names in this dedicated directory are candidates.
    fun prune(live: Set<String>) {
        directory.listFiles()?.forEach { file ->
            if (file.name !in live && generated.matches(file.name.removeSuffix(".part"))) file.delete()
        }
    }

    /** Only keys removed by the committed replacement. Never scan unrelated documents or pending files. */
    fun retire(keys: Set<String>): Boolean {
        var complete = true
        for (key in keys) {
            if (!generated.matches(key)) continue
            val file = File(directory, key)
            if (file.exists() && (!file.isFile || !file.delete())) complete = false
        }
        return complete
    }

    suspend fun thumbnail(key: String): Bitmap? = withContext(images) {
        if (!generated.matches(key)) return@withContext null
        val file = File(directory, key)
        try {
            if (file.length() !in 1L..MaxBytes.toLong()) return@withContext null
            decodeFile(file, 640)
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun decodeFile(file: File, edge: Int): Bitmap =
        file.inputStream().use {
            val data = it.channel.map(FileChannel.MapMode.READ_ONLY, 0L, it.channel.size())
            decodeSource(ImageDecoder.createSource(data), edge)
        }

    // ImageDecoder applies EXIF orientation and rejects incomplete images by default.
    private fun decodeSource(source: ImageDecoder.Source, edge: Int) =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val largest = maxOf(info.size.width, info.size.height)
            if (largest > edge) decoder.setTargetSampleSize((largest - 1) / edge + 1)
        }
}
