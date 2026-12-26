package ru.gleb.readingjournal.data.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract

/** Only constructed from the result of CreateDocument. No retained grant or persisted output URI. */
internal class SafDocument(private val resolver: ContentResolver, private val uri: Uri) : CreatedDocument {
    override fun read() = checkNotNull(resolver.openInputStream(uri.also {
        require(it.scheme == ContentResolver.SCHEME_CONTENT)
    }))

    override fun write() = checkNotNull(resolver.openOutputStream(uri, "w"))
    override fun delete() = DocumentsContract.deleteDocument(resolver, uri)
}

/** Read-only SAF input. DISPLAY_NAME is used solely to check the extension, never as a path. */
internal fun ContentResolver.openMarkdown(uri: Uri): java.io.InputStream {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val name = android.provider.OpenableColumns.DISPLAY_NAME
    val size = android.provider.OpenableColumns.SIZE
    checkNotNull(query(uri, arrayOf(name, size), null, null, null)).use { cursor ->
        require(cursor.moveToFirst() && cursor.count == 1)
        val display = cursor.getString(cursor.getColumnIndexOrThrow(name))
        require(display != null && display.endsWith(".md", ignoreCase = true))
        val column = cursor.getColumnIndex(size)
        if (column >= 0 && !cursor.isNull(column) && cursor.getLong(column) > MAX_DOCUMENT) throw BackupTooLarge()
    }
    return checkNotNull(openInputStream(uri))
}
