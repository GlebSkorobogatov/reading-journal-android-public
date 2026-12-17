package ru.gleb.readingjournal.data.repository

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import android.net.Uri
import android.os.Build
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
        PickedCover(bytes, decode(bytes, 1600))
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
        if (Build.VERSION.SDK_INT >= 28) file.inputStream().use {
            val data = it.channel.map(FileChannel.MapMode.READ_ONLY, 0L, it.channel.size())
            decodeSource(ImageDecoder.createSource(data), edge)
        } else decode(file.readBytes(), edge)

    // ImageDecoder applies EXIF orientation and rejects incomplete images by default.
    @androidx.annotation.RequiresApi(28)
    private fun decodeSource(source: ImageDecoder.Source, edge: Int) =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val largest = maxOf(info.size.width, info.size.height)
            if (largest > edge) decoder.setTargetSampleSize((largest - 1) / edge + 1)
        }

    private fun decode(bytes: ByteArray, edge: Int): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) return decodeSource(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), edge)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        require(options.outWidth > 0 && options.outHeight > 0)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > edge) {
            options.inSampleSize *= 2
        }
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
        if (options.outMimeType != "image/jpeg") return bitmap
        val orientation = ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
        val matrix = Matrix().apply {
            when (orientation) {
                2 -> setScale(-1f, 1f)
                3 -> setRotate(180f)
                4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }
                6 -> setRotate(90f)
                7 -> { setRotate(-90f); postScale(-1f, 1f) }
                8 -> setRotate(-90f)
                else -> return bitmap
            }
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
