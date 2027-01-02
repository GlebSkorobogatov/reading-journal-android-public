package ru.gleb.readingjournal.ui.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource

internal val LocalCoverReader = staticCompositionLocalOf<suspend (String) -> ImageBitmap?> { { null } }

@Composable
internal fun coverPainter(resource: Int?, coverKey: String?): Painter? {
    if (resource != null) return painterResource(resource)
    if (coverKey == null) return null
    val reader = LocalCoverReader.current
    return key(coverKey) {
        val bitmap by produceState<ImageBitmap?>(null, reader) { value = reader(coverKey) }
        bitmap?.let { BitmapPainter(it) }
    }
}
