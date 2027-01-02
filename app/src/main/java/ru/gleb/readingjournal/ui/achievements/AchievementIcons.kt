package ru.gleb.readingjournal.ui.achievements

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import ru.gleb.readingjournal.ui.designsystem.LocalJournalColors
import ru.gleb.readingjournal.ui.designsystem.Metric

/** Original outlines in the same 24-unit coordinates as LineIcon. The adjacent text names each symbol. */
internal enum class Symbol(val path: String) {
    LENS("M17 10 A7 7 0 1 1 3 10 A7 7 0 1 1 17 10 M15 15 L21 21 M7 10 Q7 7 10 7"),
    BOOK("M12 6 Q7 3 2 5 V19 Q7 17 12 20 Q17 17 22 19 V5 Q17 3 12 6 V20 M5 9 L9 10 M15 10 L19 9"),
    COMPASS("M22 12 A10 10 0 1 1 2 12 A10 10 0 1 1 22 12 M17 7 L14 14 L7 17 L10 10 Z M10 10 L14 14"),
    LIBRARY("M2 8 L12 2 L22 8 Z M5 11 V17 M10 11 V17 M14 11 V17 M19 11 V17 M4 18 H20 M2 21 H22"),
    OWL("M4 3 L9 6 Q12 5 15 6 L20 3 V12 Q20 19 12 22 Q4 19 4 12 Z " +
        "M7 10 A2 2 0 1 0 11 10 A2 2 0 1 0 7 10 M13 10 A2 2 0 1 0 17 10 A2 2 0 1 0 13 10 M10 14 L12 16 L14 14"),
    DAYS("M3 5 H21 V21 H3 Z M3 9 H21 M7 3 V7 M17 3 V7 M8 15 L11 18 L16 12"),
    PAGES("M7 2 H16 L21 7 V18 H7 Z M16 2 V7 H21 M3 6 V22 H17 M10 10 H17 M10 14 H15"),
    PATH("M5 18 H16 C22 18 22 11 16 11 H8 C2 11 2 5 8 5 H12 M17 2 V8 M17 2 L22 4 L17 6 " +
        "M5 18 A2 2 0 1 1 1 18 A2 2 0 1 1 5 18"),
    BOOKMARK("M5 3 H19 V21 L12 16 L5 21 Z"),
    LEAF("M5 18 C0 6 13 7 20 2 Q23 23 5 18 M3 21 L15 10"),
    MOON("M20 15 A9 9 0 1 1 9 3 A10 10 0 0 0 20 15 Z"),
}

internal val Rank.symbol get() = when (this) {
    Rank.SEEKER -> Symbol.LENS
    Rank.STUDENT -> Symbol.BOOK
    Rank.EXPLORER -> Symbol.COMPASS
    Rank.KEEPER -> Symbol.LIBRARY
    Rank.SAGE -> Symbol.OWL
}

internal val Track.symbol get() = when (this) {
    Track.STREAK -> Symbol.DAYS
    Track.PAGES -> Symbol.PAGES
    Track.CYCLES -> Symbol.PATH
}

internal val PersonalIcon.symbol get() = when (this) {
    PersonalIcon.NONE -> null
    PersonalIcon.BOOKMARK -> Symbol.BOOKMARK
    PersonalIcon.LEAF -> Symbol.LEAF
    PersonalIcon.MOON -> Symbol.MOON
}

@Composable
internal fun Accent.tint(): Color = with(LocalJournalColors.current) {
    when (this@tint) {
        Accent.DEFAULT -> accent
        Accent.GREEN -> success
        Accent.AMBER -> warning
    }
}

@Composable
internal fun Outline(symbol: Symbol, color: Color = LocalJournalColors.current.accent) {
    val path = remember(symbol) { PathParser().parsePathString(symbol.path).toPath() }
    Canvas(Modifier.size(Metric.icon)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
