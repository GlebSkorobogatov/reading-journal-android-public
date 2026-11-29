package ru.gleb.readingjournal

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import ru.gleb.readingjournal.ui.designsystem.libraryBooks

class LibraryAndLauncherTest {
    private val bookPath =
        "M7,3.5 L17.5,3.5 Q19,3.5 19,5 L19,19 Q19,20.5 17.5,20.5 L7,20.5 Q5.5,20.5 5.5,19 L5.5,5 Q5.5,3.5 7,3.5 Z M8.5,3.5 L8.5,20.5"

    @Test fun catalogLibraryIconIsThreeOffsetBooksWithPageEdgesTowardTheViewer() {
        val books = libraryBooks()
        assertEquals(3, books.size)
        val lefts = books.map { it.left }.toSet()
        assertEquals("books should not share one left edge", 3, lefts.size)
        books.zipWithNext().forEach { (above, below) ->
            assertTrue("covers need a visible gap", below.top - above.bottom >= 2f)
        }
        books.forEach { book ->
            assertTrue("a lying book is wider than it is tall", book.width > book.height)
            assertEquals(2, book.pageYs.size)
            book.pageYs.forEach { y ->
                assertTrue("page lines stay inside the cover", y > book.top + 1f && y < book.bottom - 1f)
            }
            assertTrue("page block is inset from both cover boards", book.pageLeft > book.left + 2f)
            assertTrue(book.pageRight < book.right - 1.5f)
            assertTrue("the binding control bends past the cover's shoulder", book.spine >= 1f)
            val shoulder = book.left + 1.6f
            val control = book.left - book.spine
            val curveLeft = (shoulder + control) / 2f
            assertTrue("the binding stays inside the 24 grid: $curveLeft", curveLeft > 0f)
            assertTrue(book.right <= 23.5f)
            assertTrue(book.bottom <= 23.5f)
        }
        val icon = source("src/main/java/ru/gleb/readingjournal/ui/designsystem/LineIcon.kt")
        assertTrue(icon.contains("quadraticTo"))
        assertTrue(icon.contains("libraryBooks()"))
    }

    @Test fun readingAndStatisticsUseTheApprovedNavigationContours() {
        assertNavigationVector("reading",
            "M6.5,2.5 H17.5 A2,2 0,0 1,19.5,4.5 V19.5 A2,2 0,0 1,17.5,21.5 " +
                "H6.5 A2,2 0,0 1,4.5,19.5 V4.5 A2,2 0,0 1,6.5,2.5 Z M9,2.5 V21.5")
        assertNavigationVector("statistics", "M3,3 V21 H21 M8,16 V12 M14,16 V8 M20,16 V3")
    }

    @Test fun libraryUsesTwoUprightBooksAndOneAngledBookWithoutClipping() {
        assertNavigationVector("library",
            "M4.1,3 H7.4 A1.1,1.1 0,0 1,8.5,4.1 V19.9 A1.1,1.1 0,0 1,7.4,21 " +
                "H4.1 A1.1,1.1 0,0 1,3,19.9 V4.1 A1.1,1.1 0,0 1,4.1,3 Z " +
                "M9.6,5 H12.9 A1.1,1.1 0,0 1,14,6.1 V19.9 A1.1,1.1 0,0 1,12.9,21 " +
                "H9.6 A1.1,1.1 0,0 1,8.5,19.9 V6.1 A1.1,1.1 0,0 1,9.6,5 Z " +
                "M14.4,5.4 L18.6,4 Q19.3,3.8 19.5,4.6 L23,18.8 Q23.2,19.5 22.4,19.7 " +
                "L18.3,21 Q17.5,21.2 17.3,20.4 L13.8,6.4 Q13.6,5.6 14.4,5.4 Z")
        // The rightmost quadratic reaches its maximum x at t = 0.2.
        // The control point x = 23.2 is not a point on the curve.
        val rightmostX = 0.8 * 0.8 * 23.0 + 2 * 0.8 * 0.2 * 23.2 + 0.2 * 0.2 * 22.4
        val halfStroke = 1.9 / 2
        assertTrue("stroke reaches x=${rightmostX + halfStroke}", rightmostX + halfStroke < 24.0)
    }

    @Test fun launcherKeepsTheOriginalReadingIconInsideTheSafeCircle() {
        assertTrue(source("src/main/res/drawable/ic_closed_book.xml").contains(bookPath))
        val foreground = source("src/main/res/drawable/ic_launcher_foreground.xml")
        val monochrome = source("src/main/res/drawable/ic_launcher_monochrome.xml")
        val adaptive = source("src/main/res/mipmap-anydpi/ic_launcher.xml")
        assertTrue(foreground.contains(bookPath))
        assertTrue(monochrome.contains(bookPath))
        assertTrue(foreground.contains("@color/launcher_ink"))
        assertTrue(foreground.contains("@color/launcher_page"))
        assertTrue(adaptive.contains("@drawable/ic_launcher_foreground"))
        assertTrue(adaptive.contains("@drawable/ic_launcher_monochrome"))
        assertTrue(adaptive.contains("@color/launcher_background"))
        val scale = 2.76f
        val pivotX = 12.25f
        val pivotY = 12f
        val translateX = 41.75f
        val translateY = 42f
        listOf(foreground, monochrome).forEach { xml ->
            assertTrue(xml.contains("android:scaleX=\"2.76\""))
            assertTrue(xml.contains("android:scaleY=\"2.76\""))
            assertTrue(xml.contains("android:pivotX=\"12.25\""))
            assertTrue(xml.contains("android:translateX=\"41.75\""))
            assertTrue(xml.contains("android:translateY=\"42\""))
        }
        val corners = listOf(5.5f to 3.5f, 19f to 3.5f, 19f to 20.5f, 5.5f to 20.5f)
        val halfStroke = 1.5f * scale / 2f
        corners.forEach { (x, y) ->
            val mappedX = pivotX + (x - pivotX) * scale + translateX
            val mappedY = pivotY + (y - pivotY) * scale + translateY
            val reach = hypot(mappedX - 54f, mappedY - 54f) + halfStroke
            assertTrue("stroke leaves the 66dp safe circle: $reach", reach < 33f)
        }
    }

    private fun assertNavigationVector(name: String, expectedPath: String) {
        val xml = source("src/main/res/drawable/ic_nav_$name.xml")
        val vector = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(xml.byteInputStream()).documentElement
        val android = "http://schemas.android.com/apk/res/android"
        assertEquals("vector", vector.tagName)
        assertEquals("28dp", vector.getAttributeNS(android, "width"))
        assertEquals("28dp", vector.getAttributeNS(android, "height"))
        assertEquals("24", vector.getAttributeNS(android, "viewportWidth"))
        assertEquals("24", vector.getAttributeNS(android, "viewportHeight"))
        val paths = vector.getElementsByTagName("path")
        assertEquals(1, paths.length)
        val path = paths.item(0) as Element
        assertEquals(expectedPath, path.getAttributeNS(android, "pathData"))
        assertEquals("1.9", path.getAttributeNS(android, "strokeWidth"))
        assertEquals("round", path.getAttributeNS(android, "strokeLineCap"))
        assertEquals("round", path.getAttributeNS(android, "strokeLineJoin"))
        assertTrue(path.getAttributeNS(android, "fillColor").isEmpty())
    }

    private fun source(relative: String): String {
        val file = listOf(File(relative), File("app/$relative")).first { it.isFile }
        return file.readText()
    }
}
