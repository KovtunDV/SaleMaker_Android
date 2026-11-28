package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Разбор CSV пакета АПК: BOM, разделитель, кавычки, CRLF, дубликаты заголовков. */
class CsvTest {

    @Test
    fun parsesBomSemicolonCrlf() {
        val table = Csv.parse("\uFEFFНомер;Серийный номер\r\n1;ABC\r\n")
        assertEquals(listOf("Номер", "Серийный номер"), table.headers)
        assertEquals(listOf("1", "ABC"), table.rows[0])
    }

    @Test
    fun detectsCommaDelimiter() {
        val text = "a,b,c\n1,2,3\n"
        assertEquals(',', Csv.delimiterOf(text))
        val table = Csv.parse(text)
        assertEquals(listOf("a", "b", "c"), table.headers)
        assertEquals(listOf("1", "2", "3"), table.rows[0])
    }

    @Test
    fun detectsSemicolonDelimiter() {
        val text = "\"Монитор Dell 23\"\" E2316H\";На складе\r\n"
        assertEquals(';', Csv.delimiterOf(text))
    }

    @Test
    fun keepsDelimiterAndDoubledQuotes() {
        val table = Csv.parse("a;b\r\n\"x;y\";\"Он сказал \"\"да\"\"\"\r\n")
        assertEquals("x;y", table.rows[0][0])
        assertEquals("Он сказал \"да\"", table.rows[0][1])
    }

    @Test
    fun multilineValueStaysOneRecord() {
        val table = Csv.parse("a;b\r\n\"line1\nline2\";2\r\n")
        assertEquals(1, table.rows.size)
        assertEquals("line1\nline2", table.rows[0][0])
    }

    @Test
    fun ignoresTrailingEmptyLines() {
        val table = Csv.parse("a;b\r\n1;2\r\n;;\r\n\r\n")
        assertEquals(1, table.rows.size)
    }

    /** Нумерация строк данных идёт по записям, а не по физическим строкам файла. */
    @Test
    fun rowNumbersCountRecordsNotLines() {
        val numbers = ArrayList<Int>()
        Csv.forEachRow(
            text = "a;b\r\n\"1\n2\";x\r\n3;y\r\n",
            onHeader = { },
            onRow = { number, _ -> numbers.add(number) },
        )
        assertEquals(listOf(1, 2), numbers)
    }

    @Test
    fun columnNamesMatchIgnoringCaseAndPunctuation() {
        val index = ColumnIndex(
            listOf(
                "Номер по п/п на устройстве",
                "акт УИ",
                "ОС (на балансе/Внесистемный учет)",
                "Наименование в SAP",
            )
        )
        assertEquals(0, index.indexOf("Номер по п/п на устройстве"))
        assertEquals(1, index.indexOf("Акт УИ"))
        assertEquals(1, index.indexOf("акт уи"))
        assertEquals(2, index.indexOf("ОС (на балансе/внесистемный)"))
        assertEquals(-1, index.indexOf("Нет такой колонки"))
    }

    @Test
    fun duplicateHeadersResolveByDeclaredPosition() {
        val index = ColumnIndex(
            headers = listOf("Номер пакета", "Фото-1", "Номер пакета"),
            declared = listOf("Номер пакета", "Фото-1", "Номер пакета 2"),
        )
        assertEquals(0, index.indexOf("Номер пакета"))
        assertEquals(2, index.indexOf("Номер пакета 2"))
        assertEquals(listOf(0), index.positionsOf("Номер пакета"))
    }

    @Test
    fun valueReadsCellByColumnName() {
        val index = ColumnIndex(listOf("Серийный номер", "Инв.номер"))
        val row = listOf("ABC123", "604000083687")
        assertEquals("604000083687", index.value(row, "инв номер"))
        assertEquals("", index.value(listOf("ABC123"), "Инв.номер"))
    }

    @Test
    fun writesQuotedLine() {
        val line = Csv.line(listOf("a;b", "обычное", "с \"кавычкой\""))
        assertTrue(line.startsWith("\"a;b\";"))
        assertTrue(line.endsWith(";\"с \"\"кавычкой\"\"\""))
    }

    @Test
    fun parsesRealReferenceHeader() {
        val header = "Номер по п/п на устройстве;акт УИ;Тип оборудования;Серийный номер;Инв.номер;" +
            "Остаточная стоимость;Дата ввода в эксплуатацию;Местонахождение;" +
            "ОС (на балансе/Внесистемный учет);Наименование в SAP"
        val table = Csv.parse(header + "\r\n")
        assertEquals(10, table.headers.size)
        val index = ColumnIndex(table.headers)
        assertEquals(3, index.indexOf("Серийный номер"))
        assertEquals(4, index.indexOf("Инв.номер"))
        assertEquals(9, index.indexOf("Наименование в SAP"))
        assertEquals(8, index.indexOf("ОС (на балансе/Внесистемный учет)"))
    }
}
