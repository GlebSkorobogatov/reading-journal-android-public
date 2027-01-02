package ru.gleb.readingjournal.ui.forms

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource

@Composable
internal fun CoverPreview(@DrawableRes cover: Int, onBack: () -> Unit, onUse: () -> Unit) {
    CoverPreview(painterResource(cover), coverChoices.firstOrNull { it.first == cover }?.second, onBack, onUse)
}
