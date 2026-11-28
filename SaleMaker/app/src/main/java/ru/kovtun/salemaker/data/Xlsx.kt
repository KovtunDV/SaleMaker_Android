package ru.kovtun.salemaker.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Минимальный потоковый разбор XLSX без сторонних библиотек:
 * читаем sharedStrings и sheet1.xml через XmlPullParser, строку отдаём по мере разбора.
 */
object XlsxReader {

    fun columnIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1) else break
        }
        return n - 1
    }

    fun columnName(index: Int): String {
        var i = index + 1
        val sb = StringBuilder()
        while (i > 0) {
            val r = (i - 1) % 26
            sb.insert(0, ('A' + r))
            i = (i - 1) / 26
        }
        return sb.toString()
    }

    /** Читает лист: onRow(номер строки с 1, значения по индексам колонок). */
    fun read(file: File, onRow: (Int, Map<Int, String>) -> Unit) {
        ZipFile(file).use { zip ->
            val shared = readSharedStrings(zip)
            val sheet = zip.getEntry("xl/worksheets/sheet1.xml") ?: return
            zip.getInputStream(sheet).use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, "UTF-8")
                var rowNum = 0
                var cellCol = -1
                var cellType: String? = null
                val row = HashMap<Int, String>()
                var text = StringBuilder()
                var inCell = false
                var inValue = false
                var inInline = false

                while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                    when (parser.eventType) {
                        XmlPullParser.START_TAG -> when (parser.name) {
                            "row" -> {
                                rowNum = parser.getAttributeValue(null, "r")?.toIntOrNull() ?: (rowNum + 1)
                                row.clear()
                            }
                            "c" -> {
                                val ref = parser.getAttributeValue(null, "r") ?: ""
                                cellCol = columnIndex(ref)
                                cellType = parser.getAttributeValue(null, "t")
                                text = StringBuilder()
                            }
                            "v" -> inValue = true
                            "is" -> inInline = true
                            "t" -> if (inInline) inValue = true
                        }

                        XmlPullParser.TEXT -> if (inValue) text.append(parser.text)

                        XmlPullParser.END_TAG -> when (parser.name) {
                            "v" -> inValue = false
                            "t" -> if (inInline) inValue = false
                            "is" -> inInline = false
                            "c" -> {
                                if (cellCol >= 0) {
                                    val raw = text.toString()
                                    val value = when (cellType) {
                                        "s" -> shared.getOrNull(raw.toIntOrNull() ?: -1) ?: ""
                                        // ячейка-дата в ISO: 2026-11-01T00:00:00 → «2026-11-01» как текст
                                        "d" -> raw.substringBefore('T')
                                        else -> raw
                                    }
                                    if (value.isNotBlank()) row[cellCol] = value.trim()
                                }
                                inCell = false
                            }
                            "row" -> onRow(rowNum, HashMap(row))
                        }
                    }
                    parser.next()
                }
            }
        }
    }

    private fun readSharedStrings(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val out = ArrayList<String>(4096)
        zip.getInputStream(entry).use { input: InputStream ->
            val parser = Xml.newPullParser()
            parser.setInput(input, "UTF-8")
            var sb = StringBuilder()
            var inSi = false
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> if (parser.name == "si") {
                        inSi = true
                        sb = StringBuilder()
                    }
                    XmlPullParser.TEXT -> if (inSi) sb.append(parser.text)
                    XmlPullParser.END_TAG -> if (parser.name == "si") {
                        out.add(sb.toString())
                        inSi = false
                    }
                }
                parser.next()
            }
        }
        return out
    }
}

/** Сборка простого XLSX: заголовки жирным, значения как inline-строки, ширины колонок. */
object XlsxWriter {

    fun write(file: File, rows: List<List<String>>, headerRows: Int = 2, widths: List<Int>? = null) {
        file.parentFile?.mkdirs()
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            entry(zip, "[Content_Types].xml", CONTENT_TYPES)
            entry(zip, "_rels/.rels", RELS)
            entry(zip, "xl/workbook.xml", WORKBOOK)
            entry(zip, "xl/_rels/workbook.xml.rels", WB_RELS)
            entry(zip, "xl/styles.xml", STYLES)
            entry(zip, "xl/worksheets/sheet1.xml", sheetXml(rows, headerRows, widths))
        }
    }

    private fun entry(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun esc(s: String): String = buildString(s.length + 16) {
        for (ch in s) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\n' -> append("&#10;")
            else -> if (ch.code < 32 && ch != '\t') Unit else append(ch)
        }
    }

    private fun sheetXml(rows: List<List<String>>, headerRows: Int, widths: List<Int>?): String {
        val sb = StringBuilder(1 shl 16)
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        if (widths != null && widths.isNotEmpty()) {
            sb.append("<cols>")
            widths.forEachIndexed { i, w ->
                sb.append("""<col min="${i + 1}" max="${i + 1}" width="$w" customWidth="1"/>""")
            }
            sb.append("</cols>")
        }
        sb.append("<sheetData>")
        rows.forEachIndexed { r, row ->
            sb.append("""<row r="${r + 1}">""")
            row.forEachIndexed { c, value ->
                if (value.isEmpty()) return@forEachIndexed
                val ref = XlsxReader.columnName(c) + (r + 1)
                val style = if (r < headerRows) 1 else 0
                sb.append("""<c r="$ref" s="$style" t="inlineStr"><is><t xml:space="preserve">""")
                sb.append(esc(value))
                sb.append("</t></is></c>")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private const val CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""

    private const val RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private const val WORKBOOK = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
<sheets><sheet name="Реестр" sheetId="1" r:id="rId1"/></sheets>
</workbook>"""

    private const val WB_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

    private const val STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>
<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>
<borders count="1"><border/></borders>
<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
<cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs>
</styleSheet>"""
}

/**
 * Приводит значение даты к тексту вида 2026-11-01.
 * Числовые серийные номера Excel (дата в файле) переводятся в дату,
 * уже готовый текст остаётся как есть, время отбрасывается.
 */
fun excelDateText(raw: String): String {
    val value = raw.trim()
    if (value.isEmpty()) return ""
    // уже текст-дата
    if (Regex("""^\d{4}-\d{2}-\d{2}""").containsMatchIn(value)) return value.take(10)
    if (Regex("""^\d{2}\.\d{2}\.\d{4}$""").matches(value)) {
        val (d, m, y) = value.split(".")
        return "$y-$m-$d"
    }
    val serial = value.toDoubleOrNull() ?: return value
    if (serial < 20000.0 || serial > 80000.0) return value
    val millis = ((serial - 25569.0) * 86_400_000.0).toLong()
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
    return fmt.format(java.util.Date(millis))
}
