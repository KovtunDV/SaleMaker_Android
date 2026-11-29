package ru.kovtun.salemaker

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.kovtun.salemaker.data.RegistryHeader

/**
 * Шапка реестра по шаблону: копируются все строки до `start_row`,
 * `header_row` указывает строку с названиями столбцов.
 */
class RegistryHeaderTest {

    private val row1 = listOf("Номер по п/п на устройстве", "Тип оборудования", "Серийный номер")
    private val row2 = listOf("", "", "")

    @Test
    fun `header_row 1 и start_row 3 — в шапку идут две первые строки шаблона`() {
        val block = RegistryHeader.headerBlock(listOf(row1, row2), startRow = 3, columnCount = 3)
        assertEquals(2, block.size)
        assertEquals(row1, block[0])
        assertEquals(row2, block[1])
    }

    @Test
    fun `одна строка шаблона дополняется пустой до start_row`() {
        val block = RegistryHeader.headerBlock(listOf(row1), startRow = 3, columnCount = 3)
        assertEquals(2, block.size)
        assertEquals(row1, block[0])
        assertEquals(listOf("", "", ""), block[1])
    }

    @Test
    fun `строки шапки выравниваются по ширине таблицы`() {
        val block = RegistryHeader.headerBlock(listOf(row1), startRow = 2, columnCount = 5)
        assertEquals(1, block.size)
        assertEquals(5, block[0].size)
        assertEquals(row1, block[0].take(3))
        assertEquals(listOf("", ""), block[0].drop(3))
    }

    @Test
    fun `строки шаблона сверх start_row не попадают в шапку`() {
        val row3 = listOf("данные", "данные", "данные")
        val block = RegistryHeader.headerBlock(listOf(row1, row2, row3), startRow = 3, columnCount = 3)
        assertEquals(2, block.size)
        assertEquals(row1, block[0])
        assertEquals(row2, block[1])
    }

    @Test
    fun `start_row 1 — шапка из одной строки`() {
        assertEquals(1, RegistryHeader.headerRowCount(1))
        assertEquals(2, RegistryHeader.headerRowCount(3))
        assertEquals(4, RegistryHeader.headerRowCount(5))
    }

    @Test
    fun `названия столбцов ищутся в строке header_row`() {
        // первая строка — общий заголовок реестра, названия столбцов во второй
        val title = listOf("Реестр оборудования по состоянию на 28.11.2026")
        val names = listOf("Номер по п/п на устройстве", "Тип оборудования", "Серийный номер")
        val rows = listOf(title, names)

        assertEquals(2, RegistryHeader.findColumn(rows, headerRow = 2, prefix = "Серийный номер"))
        assertEquals(0, RegistryHeader.findColumn(rows, headerRow = 2, prefix = "Номер по п/п"))
        // в строке заголовка таких названий нет — поиск падает на строку header_row
        assertEquals(1, RegistryHeader.findColumn(rows, headerRow = 2, prefix = "Тип оборуд"))
    }

    @Test
    fun `поиск по началу названия и по регистру`() {
        val rows = listOf(listOf("Серийный номер", "Наименование в SAP"))
        assertEquals(0, RegistryHeader.findColumn(rows, 1, "серийный"))
        assertEquals(1, RegistryHeader.findColumn(rows, 1, "  Наименование"))
        assertEquals(-1, RegistryHeader.findColumn(rows, 1, "Город"))
        assertEquals(-1, RegistryHeader.findColumn(rows, 1, "   "))
    }

    @Test
    fun `если в header_row не найдено — ищем в остальных строках шапки`() {
        val rows = listOf(
            listOf("Город", "Склад"),
            listOf("Номер по п/п", "Техника"),
        )
        assertEquals(0, RegistryHeader.findColumn(rows, 2, "Город"))
        assertEquals(1, RegistryHeader.findColumn(rows, 1, "Техника"))
    }
}
