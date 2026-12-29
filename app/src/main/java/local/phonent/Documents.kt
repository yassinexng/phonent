package local.phonent

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.text.*
import android.text.style.StyleSpan
import android.util.Xml
import android.webkit.MimeTypeMap
import org.xmlpull.v1.XmlPullParser
import java.io.*
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Local document export and bounded text extraction. */
object Documents {
    /** Writes simple Markdown as pdf, docx, pptx or image (PNG) to out. */
    fun make(kind: String, title: String, text: String, out: File) {
        try {
            val blocks = parse(text)
            when (kind) {
                "pdf" -> pdf(title, blocks, out)
                "image" -> poster(title, blocks, out)
                "docx" -> office(out) { word(title, blocks) }
                "pptx" -> office(out) { deck(title, blocks) }
                else -> error("Unsupported format")
            }
        } catch (_: Exception) { throw IOException("Could not create the document.") }
    }

    private data class Block(val s: String, val level: Int = 0, val mark: String = "",
                             val cells: List<String> = emptyList()) {
        val line get() = if (mark.isEmpty()) s else "$mark  $s"
    }
    private val prefix = Regex("""(#{1,3}|[-*]|\d+\.)\s+(.+)""")
    private val divider = Regex(":?-+:?")
    private fun parse(text: String) = buildList<Block> {
        val paragraph = StringBuilder()
        fun flush() {
            if (paragraph.isNotEmpty()) add(Block(paragraph.toString()))
            paragraph.clear()
        }
        for (raw in text.lineSequence()) {
            val s = raw.trim()
            val m = prefix.matchEntire(s)
            if (s.isEmpty() || s == "---" || m != null || s.startsWith('|')) flush()
            when {
                s.isEmpty() -> continue
                s == "---" -> add(Block("", -1))
                m != null -> {
                    val (tag, body) = m.destructured
                    if (tag.startsWith('#')) add(Block(body, tag.length))
                    else add(Block(body, mark = if (tag.endsWith('.')) tag else "•"))
                }
                s.startsWith('|') -> {
                    val cells = s.drop(1).removeSuffix("|").split('|').map { it.trim() }
                    if (!cells.all(divider::matches)) add(Block(cells.joinToString("  |  "), cells = cells))
                }
                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append(' ')
                    paragraph.append(s)
                }
            }
        }
        flush()
    }
    private fun rtl(s: String) = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(s, 0, s.length)
    private fun paint(size: Float, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        color = Color.BLACK
    }
    private fun layout(s: String, width: Int, size: Float, bold: Boolean, white: Boolean = false): StaticLayout {
        val spans = SpannableStringBuilder()
        s.split("**").forEachIndexed { i, part ->
            val start = spans.length
            spans.append(part)
            if (i % 2 == 1) spans.setSpan(StyleSpan(Typeface.BOLD), start, spans.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val p = paint(size, bold)
        if (white) p.color = Color.WHITE
        return StaticLayout.Builder.obtain(spans, 0, spans.length, p, width)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR).setLineSpacing(0f, 1.15f).build()
    }

    private fun pdf(title: String, blocks: List<Block>, out: File) {
        val doc = PdfDocument()
        var number = 0
        var y = 56
        fun start(): PdfDocument.Page {
            y = 56
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, ++number).create())
            val canvas = requireNotNull(page.canvas)
            canvas.drawColor(Color.WHITE)
            canvas.drawText(number.toString(), 292f, 814f, paint(10f))
            return page
        }
        var page = start()
        val rule = Paint().apply { color = Color.LTGRAY; strokeWidth = 0.6f }
        fun row(cells: List<String>, size: Float, bold: Boolean, table: Boolean) {
            val width = 483 / cells.size
            val pad = if (table) 4 else 0
            val columns = cells.map { layout(it, width - pad * 2, size, bold) }
            for (i in 0 until columns.maxOf { it.lineCount }) {
                val h = columns.maxOf { if (i < it.lineCount) it.getLineTop(i + 1) - it.getLineTop(i) else 0 }
                if (y + h + pad * 2 > 786) {
                    doc.finishPage(page)
                    page = start()
                }
                if (i == 0) y += pad
                val canvas = requireNotNull(page.canvas)
                columns.forEachIndexed { j, col ->
                    if (i < col.lineCount) {
                        val top = col.getLineTop(i)
                        canvas.save()
                        canvas.translate((56 + j * width + pad).toFloat(), (y - top).toFloat())
                        canvas.clipRect(0, top, col.width, col.getLineTop(i + 1))
                        col.draw(canvas)
                        canvas.restore()
                    }
                }
                y += h
            }
            y += if (table) pad else 8
            if (table) requireNotNull(page.canvas).drawLine(56f, y.toFloat(), 539f, y.toFloat(), rule)
        }
        try {
            row(listOf(title), 28f, true, false)
            var table = false
            for (b in blocks) {
                if (b.cells.isNotEmpty()) b.cells.chunked(16).forEach { row(it, 10f, !table, true) }
                else if (b.level >= 0) {
                    if (table || b.level > 0) y += 8
                    row(listOf(b.line), floatArrayOf(12f, 21f, 17f, 14f)[b.level], b.level > 0, false)
                } else y += 10
                table = b.cells.isNotEmpty()
            }
        } finally { doc.finishPage(page) }
        try { out.outputStream().use { doc.writeTo(it) } } finally { doc.close() }
    }

    private fun poster(title: String, blocks: List<Block>, out: File) {
        val bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, 1080f, 1350f, Color.rgb(65, 69, 76), Color.rgb(25, 27, 31), Shader.TileMode.CLAMP)
            })
            val body = blocks.joinToString("\n\n") { if (it.level > 0) "**${it.s}**" else it.line }
            var size = 44f
            while (true) {
                val head = layout(title, 912, size * 1.9f, true, true)
                val copy = layout(body, 912, size, false, true)
                val height = head.height + copy.height + 44
                if (height <= 1180 || size <= 4f) {
                    val scale = minOf(1f, 1180f / height)
                    canvas.translate(540f - 456f * scale, (1350f - height * scale) / 2)
                    canvas.scale(scale, scale)
                    head.draw(canvas)
                    canvas.translate(0f, head.height + 44f)
                    copy.draw(canvas)
                    break
                }
                size *= 0.9f
            }
            out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    private const val SCHEMA = "http://schemas.openxmlformats.org"
    private const val REL = "$SCHEMA/officeDocument/2006/relationships"
    private const val PACKAGE = "$SCHEMA/package/2006"
    private const val OFFICE = "application/vnd.openxmlformats-officedocument"
    private const val WORD = "$OFFICE.wordprocessingml"
    private const val PPT = "$OFFICE.presentationml"
    private const val W = "$SCHEMA/wordprocessingml/2006/main"
    private const val A = "$SCHEMA/drawingml/2006/main"
    private const val NS = "xmlns:p='$SCHEMA/presentationml/2006/main' xmlns:a='$A' xmlns:r='$REL'"

    private fun escape(s: String) = buildString {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when (cp) {
                38 -> append("&amp;")
                60 -> append("&lt;")
                62 -> append("&gt;")
                34 -> append("&quot;")
                39 -> append("&apos;")
                9, 10, 13, in 32..0xd7ff, in 0xe000..0xfffd, in 0x10000..0x10ffff -> appendCodePoint(cp)
            }
        }
    }

    private class Parts(private val zip: ZipOutputStream) {
        private val types = StringBuilder()
        fun put(path: String, xml: String, type: String = "") {
            if (type.isNotEmpty()) types.append("<Override PartName='/$path' ContentType='$type+xml'/>")
            zip.putNextEntry(ZipEntry(path))
            zip.write(xml.toByteArray())
            zip.closeEntry()
        }
        fun links(path: String, targets: List<Pair<String, String>>) {
            val rows = targets.mapIndexed { i, (kind, target) ->
                "<Relationship Id='rId${i + 1}' Type='$REL/$kind' Target='$target'/>"
            }.joinToString("")
            put(path, "<Relationships xmlns='$PACKAGE/relationships'>$rows</Relationships>")
        }
        fun finish() = put("[Content_Types].xml", "<Types xmlns='$PACKAGE/content-types'>" +
            "<Default Extension='rels' ContentType='application/vnd.openxmlformats-package.relationships+xml'/>" +
            "<Default Extension='xml' ContentType='application/xml'/>$types</Types>")
    }
    private fun office(file: File, write: Parts.() -> Unit) {
        ZipOutputStream(file.outputStream().buffered()).use { zip -> Parts(zip).apply(write).finish() }
    }

    private fun wp(s: String, style: String = "Normal", num: Int = 0, bold: Boolean = false) = buildString {
        append("<w:p><w:pPr><w:pStyle w:val='$style'/>")
        if (num > 0) append("<w:numPr><w:ilvl w:val='0'/><w:numId w:val='$num'/></w:numPr>")
        if (rtl(s)) append("<w:bidi/>")
        append("</w:pPr>")
        s.split("**").forEachIndexed { i, part ->
            append("<w:r>")
            if (bold || i % 2 == 1) append("<w:rPr><w:b/><w:bCs/></w:rPr>")
            append("<w:t xml:space='preserve'>${escape(part)}</w:t></w:r>")
        }
        append("</w:p>")
    }
    private fun Parts.word(title: String, blocks: List<Block>) {
        links("_rels/.rels", listOf("officeDocument" to "word/document.xml"))
        links("word/_rels/document.xml.rels", listOf("styles" to "styles.xml", "numbering" to "numbering.xml"))
        val styles = buildString {
            append("<w:styles xmlns:w='$W'><w:style w:type='paragraph' w:default='1' w:styleId='Normal'>" +
                "<w:name w:val='Normal'/><w:pPr><w:spacing w:after='140'/></w:pPr><w:rPr><w:sz w:val='23'/></w:rPr></w:style>")
            for ((i, size) in listOf(52, 40, 32, 27).withIndex()) {
                val id = if (i == 0) "Title" else "Heading$i"
                val label = if (i == 0) id else "heading $i"
                append("<w:style w:type='paragraph' w:styleId='$id'><w:name w:val='$label'/><w:basedOn w:val='Normal'/>" +
                    "<w:next w:val='Normal'/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before='220'/>")
                if (i > 0) append("<w:outlineLvl w:val='${i - 1}'/>")
                append("</w:pPr><w:rPr><w:b/><w:bCs/><w:sz w:val='$size'/><w:szCs w:val='$size'/></w:rPr></w:style>")
            }
            append("</w:styles>")
        }
        put("word/styles.xml", styles, "$WORD.styles")
        val nums = StringBuilder("<w:numbering xmlns:w='$W'>")
        for ((i, kind) in listOf("bullet", "decimal").withIndex()) {
            val mark = if (i == 0) "•" else "%1."
            nums.append("<w:abstractNum w:abstractNumId='$i'><w:multiLevelType w:val='singleLevel'/><w:lvl w:ilvl='0'>" +
                "<w:start w:val='1'/><w:numFmt w:val='$kind'/><w:lvlText w:val='$mark'/><w:lvlJc w:val='left'/>" +
                "<w:pPr><w:tabs><w:tab w:val='num' w:pos='720'/></w:tabs><w:ind w:left='720' w:hanging='360'/></w:pPr></w:lvl></w:abstractNum>")
        }
        val doc = buildString {
            append("<w:document xmlns:w='$W'><w:body>${wp(title, "Title")}")
            var id = 0
            var previous = -1
            var index = 0
            while (index < blocks.size) {
                val b = blocks[index++]
                val kind = when (b.mark) { "" -> -1; "•" -> 0; else -> 1 }
                if (kind >= 0 && kind != previous) {
                    id++
                    val start = b.mark.dropLast(1).toIntOrNull() ?: 1
                    nums.append("<w:num w:numId='$id'><w:abstractNumId w:val='$kind'/><w:lvlOverride w:ilvl='0'>" +
                        "<w:startOverride w:val='$start'/></w:lvlOverride></w:num>")
                }
                previous = kind
                when {
                    b.cells.isNotEmpty() -> {
                        val first = index - 1
                        while (index < blocks.size && blocks[index].cells.isNotEmpty()) index++
                        val rows = blocks.subList(first, index)
                        val count = rows.maxOf { it.cells.size }
                        val width = 9600 / count
                        append("<w:tbl><w:tblPr><w:tblW w:w='9600' w:type='dxa'/><w:tblBorders>")
                        for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV"))
                            append("<w:$side w:val='single' w:sz='4' w:color='D3D7DC'/>")
                        append("</w:tblBorders></w:tblPr><w:tblGrid>${"<w:gridCol w:w='$width'/>".repeat(count)}</w:tblGrid>")
                        rows.forEachIndexed { r, row ->
                            append("<w:tr>")
                            repeat(count) { j ->
                                append("<w:tc><w:tcPr><w:tcW w:w='$width' w:type='dxa'/></w:tcPr>")
                                append(wp(row.cells.getOrNull(j).orEmpty(), bold = r == 0)).append("</w:tc>")
                            }
                            append("</w:tr>")
                        }
                        append("</w:tbl>")
                    }
                    b.level > 0 -> append(wp(b.s, "Heading${b.level}"))
                    else -> append(wp(b.s, num = if (kind >= 0) id else 0))
                }
            }
            append("<w:sectPr><w:pgSz w:w='11906' w:h='16838'/><w:pgMar w:top='1153' w:right='1153' w:bottom='1153' " +
                "w:left='1153' w:header='600' w:footer='600' w:gutter='0'/></w:sectPr></w:body></w:document>")
        }
        put("word/document.xml", doc, "$WORD.document.main")
        put("word/numbering.xml", "$nums</w:numbering>", "$WORD.numbering")
    }

    private fun theme() = buildString {
        append("<a:theme xmlns:a='$A' name='Paper'><a:themeElements><a:clrScheme name='Paper'>")
        val keys = "dk1 lt1 dk2 lt2 accent1 accent2 accent3 accent4 accent5 accent6 hlink folHlink".split(' ')
        val colors = "141820 FFFFFF 293D54 E7EFF5 26608D 249482 ED9846 8C72B7 C15C71 739456 1648A0 773780".split(' ')
        keys.forEachIndexed { i, k -> append("<a:$k><a:srgbClr val='${colors[i]}'/></a:$k>") }
        append("</a:clrScheme><a:fontScheme name='Paper'>")
        for (k in listOf("majorFont", "minorFont"))
            append("<a:$k><a:latin typeface='Arial'/><a:ea typeface=''/><a:cs typeface='Arial'/></a:$k>")
        val fill = "<a:solidFill><a:schemeClr val='phClr'/></a:solidFill>"
        append("</a:fontScheme><a:fmtScheme name='Paper'><a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst>")
        append("<a:lnStyleLst>")
        for (width in listOf(6350, 12700, 19050)) append("<a:ln w='$width'>$fill<a:prstDash val='solid'/></a:ln>")
        append("</a:lnStyleLst><a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst>")
        append("<a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>")
    }
    private fun tree(shapes: String = "") = "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id='1' name=''/><p:cNvGrpSpPr/>" +
        "<p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>$shapes</p:spTree></p:cSld>"

    private fun box(id: Int, y: Int, height: Int, lines: List<Block>) = buildString {
        val title = id == 2
        append("<p:sp><p:nvSpPr><p:cNvPr id='$id' name='Text $id'/><p:cNvSpPr txBox='1'/><p:nvPr/></p:nvSpPr>" +
            "<p:spPr><a:xfrm><a:off x='762000' y='$y'/><a:ext cx='10668000' cy='$height'/></a:xfrm>" +
            "<a:prstGeom prst='rect'><a:avLst/></a:prstGeom><a:noFill/></p:spPr>" +
            "<p:txBody><a:bodyPr><a:normAutofit/></a:bodyPr><a:lstStyle/>")
        for (line in lines) {
            val bullet = line.mark == "•"
            val s = if (bullet) line.s else line.line
            val right = rtl(s)
            val align = if (right) "r" else "l"
            val indent = if (bullet) "marL='381000' indent='-317500'" else ""
            append("<a:p><a:pPr $indent rtl='$right' algn='$align'><a:spcAft><a:spcPts val='1200'/></a:spcAft>")
            append(if (bullet) "<a:buChar char='•'/>" else "<a:buNone/>")
            append("</a:pPr>")
            s.split("**").forEachIndexed { i, part ->
                val bold = title || line.level > 0 || i % 2 == 1
                val size = if (title) 3200 else 2000
                append("<a:r><a:rPr sz='$size' b='$bold'><a:solidFill><a:srgbClr val='182536'/></a:solidFill>" +
                    "</a:rPr><a:t>${escape(part)}</a:t></a:r>")
            }
            append("</a:p>")
        }
        append("</p:txBody></p:sp>")
    }

    private fun Parts.deck(title: String, blocks: List<Block>) {
        links("_rels/.rels", listOf("officeDocument" to "ppt/presentation.xml"))
        put("ppt/theme/theme1.xml", theme(), "$OFFICE.theme")
        val map = "<p:clrMap bg1='lt1' tx1='dk1' bg2='lt2' tx2='dk2' hlink='hlink' folHlink='folHlink' " +
            (1..6).joinToString(" ") { "accent$it='accent$it'" } + "/>"
        val inherit = "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>"
        put("ppt/slideMasters/slideMaster1.xml", "<p:sldMaster $NS>${tree()}$map<p:sldLayoutIdLst>" +
            "<p:sldLayoutId id='2147483649' r:id='rId1'/></p:sldLayoutIdLst></p:sldMaster>", "$PPT.slideMaster")
        links("ppt/slideMasters/_rels/slideMaster1.xml.rels", listOf("slideLayout" to "../slideLayouts/slideLayout1.xml",
            "theme" to "../theme/theme1.xml"))
        put("ppt/slideLayouts/slideLayout1.xml", "<p:sldLayout $NS type='blank' preserve='1'>${tree()}$inherit</p:sldLayout>", "$PPT.slideLayout")
        links("ppt/slideLayouts/_rels/slideLayout1.xml.rels", listOf("slideMaster" to "../slideMasters/slideMaster1.xml"))
        val targets = mutableListOf("slideMaster" to "slideMasters/slideMaster1.xml")
        val ids = StringBuilder()
        fun slide(heading: String, body: List<Block>) {
            val n = targets.size
            targets.add("slide" to "slides/slide$n.xml")
            ids.append("<p:sldId id='${255 + n}' r:id='rId${n + 1}'/>")
            val shapes = if (body.isEmpty()) box(2, 2700000, 3000000, listOf(Block(heading)))
                else box(2, 430000, 1050000, listOf(Block(heading))) + box(3, 1560000, 4770000, body)
            put("ppt/slides/slide$n.xml", "<p:sld $NS>${tree(shapes)}$inherit</p:sld>", "$PPT.slide")
            links("ppt/slides/_rels/slide$n.xml.rels", listOf("slideLayout" to "../slideLayouts/slideLayout1.xml"))
        }
        slide(title, emptyList())
        var heading: String? = null
        val body = mutableListOf<Block>()
        fun flush() {
            val label = heading ?: title
            if (body.isEmpty() && heading != null) slide(label, emptyList())
            body.chunked(6).forEach { slide(label, it) }
            body.clear()
            heading = null
        }
        for (b in blocks) when (b.level) {
            -1 -> flush()
            1 -> { flush(); heading = b.s }
            else -> body.add(b)
        }
        flush()
        links("ppt/_rels/presentation.xml.rels", targets)
        put("ppt/presentation.xml", "<p:presentation $NS><p:sldMasterIdLst><p:sldMasterId id='2147483648' r:id='rId1'/>" +
            "</p:sldMasterIdLst><p:sldIdLst>$ids</p:sldIdLst><p:sldSz cx='12192000' cy='6858000'/>" +
            "<p:notesSz cx='6858000' cy='9144000'/></p:presentation>", "$PPT.presentation.main")
    }

    private const val DOCX = "$WORD.document"
    private const val PPTX = "$PPT.presentation"
    private const val PDF = "application/pdf"
    private val sources = ("txt log kt kts java groovy gradle py rb php js jsx ts tsx mjs cjs c cc cpp h hpp cs " +
        "rs go swift m mm scala lua r dart sh bash zsh ps1 sql xml yaml yml toml ini cfg properties jsonl " +
        "ndjson vue svelte pl ex exs hs fs asm tex diff patch").split(' ').toSet()

    /** MIME type by filename, or a generic binary type for unknown extensions. */
    fun mime(name: String): String = when (val ext = name.substringAfterLast('.').lowercase()) {
        "docx" -> DOCX
        "pptx" -> PPTX
        "pdf" -> PDF
        "png", "image" -> "image/png"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "md", "markdown" -> "text/markdown"
        "xml" -> "application/xml"
        in sources -> "text/plain"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    private fun readable(type: String?): String? = when {
        type == null -> null
        type == PDF || type == DOCX || type == PPTX -> type
        type.startsWith("text/") || type.endsWith("+json") || type in setOf("application/json", "application/xml",
            "application/javascript", "application/csv", "application/x-sh", "application/yaml") -> "text"
        else -> null
    }

    fun text(c: Context, uri: Uri, max: Int = 9000): String? {
        val pages = pages(c, uri) ?: return null
        return buildString {
            for (page in pages) {
                if (length >= max) break
                if (isNotEmpty() && last() != '\n' && last() != '\r') append('\n')
                append(page.text.take(max - length))
            }
        }
    }

    private const val LIMIT = 20 * 1024 * 1024
    private const val LARGE = "The document is too large. Try a smaller copy."
    private const val LOCKED = "The document may be password-protected. Try an unlocked copy."
    private class ReadFailure(reason: String) : IOException(reason)

    /** Null for unsupported types. Blank pages keep their original numbers. */
    fun pages(c: Context, uri: Uri): List<Page>? {
        try {
            val resolver = c.contentResolver
            val reported = try { resolver.getType(uri)?.substringBefore(';')?.trim()?.lowercase() }
                catch (_: Exception) { null }
            val type = readable(reported) ?: run {
                val name = try {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
                    }
                } catch (_: Exception) { null }
                readable(mime(name ?: uri.lastPathSegment.orEmpty()))
            } ?: return null
            if (type == PDF) {
                val fd = resolver.openFileDescriptor(uri, "r") ?: throw IOException()
                return fd.use { pdfPages(it) }
            }
            val stream = resolver.openInputStream(uri) ?: throw IOException()
            return stream.use {
                if (type == "text") {
                    val bytes = if (Build.VERSION.SDK_INT >= 33) it.readNBytes(LIMIT + 1) else readTextBytes(it)
                    if (bytes.size > LIMIT) throw ReadFailure(LARGE)
                    Pages.sections(String(bytes, Charsets.UTF_8).removePrefix("\uFEFF"))
                } else extract(it, type == PPTX)
            }
        } catch (e: ReadFailure) { throw e }
        catch (_: SecurityException) { throw IOException("Access denied. Choose the document again.") }
        catch (_: Exception) { throw IOException("The document could not be read. It may be damaged. Try another copy.") }
    }

    private fun readTextBytes(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() <= LIMIT) {
            val n = input.read(buffer, 0, minOf(buffer.size, LIMIT + 1 - out.size()))
            if (n < 0) break
            if (out.size() + n > LIMIT) throw ReadFailure(LARGE)
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun pdfPages(fd: android.os.ParcelFileDescriptor): List<Page> {
        fun read(count: Int, getText: (Int) -> String): List<Page> {
            check(count > 0)
            if (count > 50000) throw ReadFailure(LARGE)
            var left = LIMIT
            return List(count) { i ->
                val text = getText(i).trimEnd()
                left -= text.length
                if (left < 0) throw ReadFailure(LARGE)
                Page(i + 1, text)
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 35) return PdfRenderer(fd).use { pdf ->
                read(pdf.pageCount) { i -> pdf.openPage(i).use { it.textContents.joinToString("\n") { part -> part.text } } }
            }
            if (Build.VERSION.SDK_INT >= 31 && android.os.ext.SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13) {
                return android.graphics.pdf.PdfRendererPreV(fd).use { pdf ->
                    read(pdf.pageCount) { i -> pdf.openPage(i).use { it.textContents.joinToString("\n") { part -> part.text } } }
                }
            }
            throw ReadFailure("PDF text is unavailable. Update the Google Play system or send a text copy.")
        } catch (_: SecurityException) { throw ReadFailure(LOCKED) }
    }

    private val slidePath = Regex("""ppt/slides/slide(\d+)\.xml""")
    private fun extract(input: InputStream, slides: Boolean): List<Page> {
        val parts = sortedMapOf<Int, String>()
        val order = mutableListOf<String>()
        val targets = mutableMapOf<String, Int>()
        val stream = input.buffered()
        // Encrypted Office packages use a compound file instead of a ZIP.
        stream.mark(8)
        if (DataInputStream(stream).readLong() == 0xD0CF11E0A1B11AE1uL.toLong()) throw ReadFailure(LOCKED)
        stream.reset()
        ZipInputStream(stream).use { zip ->
            var left = LIMIT
            val buffer = ByteArray(8192)
            var entries = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++entries > 50000) throw ReadFailure(LARGE)
                val number = if (slides) slidePath.matchEntire(entry.name)?.groupValues?.get(1)?.toIntOrNull()
                    else if (entry.name == "word/document.xml") 0 else null
                val metadata = slides && (entry.name == "ppt/presentation.xml" || entry.name == "ppt/_rels/presentation.xml.rels")
                val data = if (number != null || metadata) ByteArrayOutputStream() else null
                // Count even skipped entries: advancing the ZIP also inflates their data.
                while (true) {
                    val n = zip.read(buffer, 0, minOf(left + 1, buffer.size))
                    if (n < 0) break
                    left -= n
                    if (left < 0) throw ReadFailure(LARGE)
                    data?.write(buffer, 0, n)
                }
                if (data == null) continue
                if (number != null) {
                    parts[number] = xmlText(data.toByteArray())
                    if (!slides) break
                } else xml(data.toByteArray()) { parser, event ->
                    if (event == XmlPullParser.START_TAG) when (parser.name) {
                        "sldId" -> if (parser.depth == 3) {
                            val id = (0 until parser.attributeCount).first {
                                parser.getAttributeName(it) == "id" && parser.getAttributeNamespace(it).isNotEmpty()
                            }
                            order.add(parser.getAttributeValue(id))
                        }
                        "Relationship" -> {
                            val path = parser.getAttributeValue(null, "Target").removePrefix("/")
                            val match = slidePath.matchEntire(path) ?: slidePath.matchEntire("ppt/$path")
                            if (match != null) targets[parser.getAttributeValue(null, "Id")] = match.groupValues[1].toInt()
                        }
                    }
                }
            }
        }
        check(parts.isNotEmpty())
        if (!slides) return Pages.sections(parts.getValue(0))
        // Reordering slides in a presentation need not rename the files.
        val numbers = if (order.isEmpty()) parts.keys else order.map { targets.getValue(it) }
        return numbers.mapIndexed { i, n -> Page(i + 1, parts.getValue(n)) }
    }

    private fun xml(data: ByteArray, visit: (XmlPullParser, Int) -> Unit) {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(data.inputStream(), null)
        while (true) {
            val event = parser.nextToken()
            if (event == XmlPullParser.END_DOCUMENT) return
            if (event == XmlPullParser.DOCDECL) throw IOException()
            visit(parser, event)
        }
    }

    private fun xmlText(data: ByteArray) = buildString {
        var inside = false
        xml(data) { parser, event ->
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "t" -> inside = true
                    "tab" -> append('\t')
                    "br", "cr" -> append('\n')
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inside = false
                    "p" -> append('\n')
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF ->
                    if (inside) append(parser.text.orEmpty())
            }
        }
    }.trimEnd()
}
