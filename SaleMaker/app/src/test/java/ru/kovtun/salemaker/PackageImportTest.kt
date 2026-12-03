package ru.kovtun.salemaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.kovtun.salemaker.data.ImportException
import ru.kovtun.salemaker.data.PackageImport

/**
 * Схема приёма пакетов 1.0: тип определяется по составу ZIP, цены — 5 колонок,
 * справочник оборудования — 6 колонок. Разбор проверяется без чтения Excel
 * (на JVM android.util.Xml недоступен).
 */
class PackageImportTest {

    private fun head(vararg names: String): List<String> = names.toList()

    @Test
    fun `тип пакета определяется по составу`() {
        assertEquals(PackageImport.Kind.SPR_OBOR, PackageImport.detect(listOf("spr_obor.xlsx")))
        assertEquals(
            PackageImport.Kind.SERVICE_UPDATE,
            PackageImport.detect(listOf("config.yaml", "template.xlsx", "reference.xlsx", "price_reference.xlsx"))
        )
        assertEquals(
            PackageImport.Kind.SERVICE_UPDATE,
            PackageImport.detect(listOf("Spav/config.yaml", "Spav/template.xlsx"))
        )
        assertEquals(null, PackageImport.detect(listOf("random.txt")))
    }

    @Test
    fun `zip-slip отклоняется`() {
        PackageImport.checkZipSlip(listOf("config.yaml", "photos/a.jpg"))
        assertThrows(ImportException::class.java) { PackageImport.checkZipSlip(listOf("../etc/passwd")) }
        assertThrows(ImportException::class.java) { PackageImport.checkZipSlip(listOf("/abs/path/file.xlsx")) }
        assertThrows(ImportException::class.java) { PackageImport.checkZipSlip(listOf("C:/windows/x.dll")) }
    }

    @Test
    fun `цены читаются по пяти колонкам`() {
        val rows = PackageImport.priceRowsFrom(
            listOf(
                PackageImport.PRICE_COLUMNS,
                listOf("Ноутбук", "DELL", "Latitude 3420", "Рабочее", "25000"),
                listOf("", "", "", "", ""),
                listOf("МФУ", "LEXMARK", "MX410de", "Рабочее", "5000"),
            )
        )
        assertEquals(2, rows.size)
        assertEquals("DELL", rows[0].vendor)
        assertEquals("25000", rows[0].price)
        assertEquals("LEXMARK", rows[1].vendor)
    }

    @Test
    fun `дубли цен по вендор-модель-состояние объединяются`() {
        val rows = PackageImport.priceRowsFrom(
            listOf(
                PackageImport.PRICE_COLUMNS,
                listOf("A", "DELL", "Latitude", "Рабочее", "100"),
                listOf("B", "DELL", "Latitude", "Рабочее", "200"),
            )
        )
        assertEquals(1, rows.size)
        assertEquals("100", rows[0].price)
    }

    @Test
    fun `цены - неверная колонка отклоняется`() {
        val e = assertThrows(ImportException::class.java) {
            PackageImport.priceRowsFrom(
                listOf(
                    head("Наименование", "Вендор", "Модель", "Состояние", "Цена"),
                    listOf("x", "y", "z", "w", "1"),
                )
            )
        }
        assertTrue(e.message!!.contains("price_reference.xlsx"))
    }

    @Test
    fun `справочник оборудования читается по шести колонкам`() {
        val rows = PackageImport.sprRowsFrom(
            listOf(
                PackageImport.SPR_COLUMNS,
                listOf("1", "Принтер", "SN001", "INV001", "МФУ Lexmark", "На балансе"),
                listOf("", "", "", "", "", ""),
                listOf("2", "Ноутбук", "SN002", "INV002", "Latitude", "Внесистемный учет"),
            )
        )
        assertEquals(2, rows.size)
        assertEquals("SN001", rows[0].serial)
        assertEquals("INV001", rows[0].inv)
        assertEquals("На балансе", rows[0].os)
        assertEquals("Принтер", rows[0].type)
        // наименование берётся из колонки «Наименование в РИТА»
        assertEquals("МФУ Lexmark", rows[0].name)
    }

    @Test
    fun `справочник оборудования - неверная колонка отклоняется`() {
        assertThrows(ImportException::class.java) {
            PackageImport.sprRowsFrom(
                listOf(
                    head("Номер", "Тип", "Серийный", "Инв", "Наименование", "ОС"),
                    listOf("1", "2", "3", "4", "5", "6"),
                )
            )
        }
    }

    @Test
    fun `пустой справочник отклоняется`() {
        assertThrows(ImportException::class.java) { PackageImport.sprRowsFrom(emptyList()) }
        assertThrows(ImportException::class.java) { PackageImport.priceRowsFrom(emptyList()) }
    }

    @Test
    fun `имя файла фото шаблона сопоставляется со слотом`() {
        // типовое имя: <тип>_<модель>_<слот>.jpg
        assertEquals(2, PackageImport.photoSlot("template_foto/Ноутбук_Latitude 3420_2.jpg", "Ноутбук", "Latitude 3420"))
        assertEquals(1, PackageImport.photoSlot("Принтер_МФУ_сканер_MX410de_1.png", "Принтер/МФУ/сканер", "MX410de"))
        assertEquals(3, PackageImport.photoSlot("template_foto/Ноутбук_Latitude 3420_3.JPG", "ноутбук", "latitude 3420"))
        // чужой шаблон
        assertEquals(null, PackageImport.photoSlot("template_foto/Ноутбук_Latitude 3420_2.jpg", "Принтер", "MX410de"))
        // без номера слота
        assertEquals(null, PackageImport.photoSlot("template_foto/Ноутбук_Latitude 3420.jpg", "Ноутбук", "Latitude 3420"))
        assertEquals(null, PackageImport.photoSlot("template_foto/x_0.jpg", "Ноутбук", "Latitude 3420"))
    }
}
