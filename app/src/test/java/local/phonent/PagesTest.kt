package local.phonent

import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class PagesTest {
    private val report = (1..100).map { n ->
        val routine = "The station recorded daily temperatures. ".repeat(60)
        Page(n, if (n == 73) routine + "The telescope weighs 714 kg." else routine)
    }

    @Test fun findsLateFactInUnderASecond() {
        val start = System.nanoTime()
        val result = Pages.rank(report, "What does the telescope weigh?", 7000)
        val elapsed = System.nanoTime() - start
        assertTrue("Ranking took ${elapsed / 1_000_000} ms", elapsed < 1_000_000_000L)
        assertEquals(setOf(73), result.shown)
        assertTrue(result.text.startsWith("[p. 73] "))
        assertTrue(result.text.contains("714 kg"))
        assertEquals(listOf(73), result.partial)
        assertEquals(99, result.omitted.size)
    }

    @Test fun noMatchDoesNotFallBackToTheStartOrSubstrings() {
        val result = Pages.rank(report, "Where is the scope in this document?", 7000)
        assertEquals("", result.text)
        assertEquals(100, result.omitted.size)
    }

    @Test fun rareTermsBeatRepetitionButOutputIsInPageOrder() {
        val pages = listOf(Page(1, "cost ".repeat(40)), Page(2, "cost"), Page(3, "quartz"))
        assertEquals(setOf(3), Pages.rank(pages, "quartz cost", 13).shown)
        assertEquals(listOf(1, 2, 3), Pages.rank(pages, "quartz cost", 500).passages.map { it.number })
    }

    @Test fun arabicLettersMarksArticleAndDigits() {
        val pages = listOf(Page(1, "الإِدَارَة"), Page(2, "١٢٣"), Page(3, "۴۵۶"))
        assertEquals(setOf(1), Pages.rank(pages, "اداره", 100).shown)
        assertEquals(setOf(2), Pages.rank(pages, "123", 100).shown)
        assertEquals(setOf(3), Pages.rank(pages, "456", 100).shown)
    }

    @Test fun accentsCaseAndSimplePlurals() {
        val pages = listOf(Page(1, "ÉCOLES"), Page(2, "ciudades"), Page(3, "battery"), Page(4, "chevaux"))
        assertEquals(setOf(1), Pages.rank(pages, "Quelle école ?", 100).shown)
        assertEquals(setOf(1), Pages.rank(pages, "ecole", 100).shown)
        assertEquals(setOf(2), Pages.rank(pages, "¿Qué ciudad?", 100).shown)
        assertEquals(setOf(3), Pages.rank(pages, "batteries", 100).shown)
        assertEquals(setOf(4), Pages.rank(pages, "cheval", 100).shown)
    }

    @Test fun keepsEvidenceAcrossWindowBoundaryAndCountsLabels() {
        val text = "x ".repeat(497) + "cobalt beacon 71 " + "y ".repeat(600)
        val pages = listOf(Page(12, text))
        val result = Pages.rank(pages, "cobalt beacon", 64)
        assertTrue(result.text.contains("cobalt beacon 71"))
        assertTrue(result.text.length <= 64)
        assertEquals(listOf(12), result.partial)
        assertTrue(Pages.rank(pages, "cobalt", 64).text.contains("cobalt beacon 71"))
        for (budget in listOf(-1, 0, 1, 8)) {
            val tiny = Pages.rank(pages, "cobalt", budget)
            assertEquals("", tiny.text)
            assertEquals(listOf(12), tiny.omitted)
        }
    }

    @Test fun summarySpansTheDocument() {
        for (question in listOf("summarise this", "Résume ce document", "لخص هذا الملف", "Resumen del texto")) {
            val result = Pages.rank(report, question, 7000)
            assertTrue(result.text.length <= 7000)
            assertTrue(1 in result.shown && 100 in result.shown && result.shown.any { it in 40..60 })
            assertEquals(100, result.shown.size + result.omitted.size)
        }
    }

    @Test fun onlyShownPagesCanBeCited() {
        val pages = listOf(Page(1, "Other"), Page(2, " \n"), Page(12, "Quartz"))
        val result = Pages.rank(pages, "Quartz", 100)
        assertEquals(listOf(1), result.omitted)
        assertEquals(listOf(2), result.unreadable)
        val answer = "Quartz [p. 12] [p. 1] [p. 2] [p. 999]"
        assertEquals(setOf(12), Pages.citations(answer, result.shown))
        assertEquals("Quartz [p. 12]", Pages.removeInvented(answer, result.shown))
        assertEquals(setOf(1, 12), Pages.rank(pages, "summary", 100).shown)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DocumentPagesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun file(ext: String) = File.createTempFile("pages", ".$ext", context.cacheDir)
    private fun archive(ext: String, vararg parts: Pair<String, String>): Uri {
        val file = file(ext)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, xml) in parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(xml.toByteArray())
                zip.closeEntry()
            }
        }
        return Uri.fromFile(file)
    }

    @Test fun slidesFollowPresentationOrderIncludingEmptySlides() {
        val uri = archive("pptx",
            "ppt/slides/slide1.xml" to "<sld><p><t>Last</t></p></sld>",
            "ppt/slides/slide2.xml" to "<sld><p/></sld>",
            "ppt/presentation.xml" to """<presentation xmlns:r="urn:rels"><sldIdLst>
                <sldId id="300" r:id="b"/><sldId id="301" r:id="a"/></sldIdLst></presentation>""",
            "ppt/_rels/presentation.xml.rels" to """<Relationships>
                <Relationship Id="a" Target="slides/slide1.xml"/><Relationship Id="b" Target="slides/slide2.xml"/>
                </Relationships>""")
        val pages = Documents.pages(context, uri)!!
        assertEquals(2, pages.size)
        assertTrue(pages.first().unreadable)
        assertEquals("[p. 2] Last", Pages.rank(pages, "last", 100).text)
    }

    @Test fun wordAndPlainTextKeepParagraphsAndLateText() {
        val paragraph = "abc ".repeat(500)
        val text = (paragraph + "\n").repeat(5) + "Fin"
        val plain = file("txt").apply { writeText("\uFEFF$text") }
        val word = archive("docx", "word/document.xml" to
            ("<document>" + "<p><t>$paragraph</t></p>".repeat(5) + "<p><t>Fin</t></p></document>"))
        for (uri in listOf(Uri.fromFile(plain), word)) {
            val pages = Documents.pages(context, uri)!!
            assertEquals(text, pages.joinToString("") { it.text })
            assertTrue(pages.dropLast(1).all { it.text.endsWith('\n') })
            assertTrue(Pages.rank(pages, "Fin", 100).text.contains("Fin"))
            assertEquals(text.take(7000), Documents.text(context, uri, 7000))
        }
    }

    @Test fun damagedAndProtectedPackagesExplainTheFailure() {
        val broken = file("docx").apply { writeText("not an archive") }
        val locked = file("pptx").apply { java.io.DataOutputStream(outputStream()).use { it.writeLong(0xD0CF11E0A1B11AE1uL.toLong()) } }
        fun reason(file: File) = assertThrows(IOException::class.java) { Documents.pages(context, Uri.fromFile(file)) }.message!!
        assertTrue(reason(broken).contains("damaged"))
        assertTrue(reason(locked).contains("password"))
    }
}
