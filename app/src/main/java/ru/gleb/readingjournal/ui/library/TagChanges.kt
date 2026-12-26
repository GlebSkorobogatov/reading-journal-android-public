package ru.gleb.readingjournal.ui.library

import ru.gleb.readingjournal.domain.model.tagKey
import ru.gleb.readingjournal.domain.model.tagLabel as normalizedLabel

internal fun String.tagLabel() = normalizedLabel()

internal fun Collection<LibraryTag>.allows(label: String, except: String? = null): Boolean =
    label.isNotBlank() && none { it.id != except && it.label.tagKey() == label.tagKey() }
