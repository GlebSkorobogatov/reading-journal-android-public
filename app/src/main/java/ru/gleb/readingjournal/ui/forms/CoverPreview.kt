package ru.gleb.readingjournal.ui.forms

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import ru.gleb.readingjournal.ui.designsystem.JournalButton
import ru.gleb.readingjournal.ui.designsystem.JournalIslandAction
import ru.gleb.readingjournal.ui.designsystem.Space

@Composable
internal fun CoverPreview(@DrawableRes cover: Int, onBack: () -> Unit, onUse: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
        .padding(start = Space.lg, end = Space.lg, top = Space.sm, bottom = Space.lg)) {
        // Put both controls beside the image in short windows so the full height remains usable.
        if (maxWidth > maxHeight) {
            val actionWidth = maxWidth * .4f
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                JournalIslandAction("Назад", onBack)
                PreviewImage(cover, Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.widthIn(max = actionWidth).align(Alignment.CenterVertically)
                    .verticalScroll(rememberScrollState())) {
                    UseCoverButton(onUse)
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                JournalIslandAction("Назад", onBack)
                PreviewImage(cover, Modifier.weight(1f).fillMaxWidth())
                UseCoverButton(onUse, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun UseCoverButton(onUse: () -> Unit, modifier: Modifier = Modifier) {
    JournalButton("Использовать обложку", onUse, modifier.testTag("cover-use"))
}

@Composable
private fun PreviewImage(@DrawableRes cover: Int, modifier: Modifier) {
    val painter = painterResource(cover)
    val size = painter.intrinsicSize
    val name = coverChoices.firstOrNull { it.first == cover }?.second
    Box(modifier, contentAlignment = Alignment.Center) {
        Image(painter, name?.let { "Предпросмотр обложки «$it»" } ?: "Предпросмотр обложки",
            Modifier.aspectRatio(size.width / size.height).testTag("cover-preview"),
            contentScale = ContentScale.Fit)
    }
}
