package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Числительные в подписях: «1 строка», «2 строки», «20411 строк». */
class PluralRowsTest {

    @Test
    fun singularAndFewAndMany() {
        assertEquals("1 строка", Util.pluralRows(1))
        assertEquals("2 строки", Util.pluralRows(2))
        assertEquals("4 строки", Util.pluralRows(4))
        assertEquals("5 строк", Util.pluralRows(5))
        assertEquals("11 строк", Util.pluralRows(11))
        assertEquals("12 строк", Util.pluralRows(12))
        assertEquals("21 строка", Util.pluralRows(21))
        assertEquals("22 строки", Util.pluralRows(22))
        assertEquals("0 строк", Util.pluralRows(0))
        assertEquals("20411 строк", Util.pluralRows(20411))
        assertEquals("1055 строк", Util.pluralRows(1055))
    }

    @Test
    fun customWordsForRecords() {
        assertEquals("1 запись", Util.pluralRows(1, "запись", "записи", "записей"))
        assertEquals("3 записи", Util.pluralRows(3, "запись", "записи", "записей"))
        assertEquals("14 записей", Util.pluralRows(14, "запись", "записи", "записей"))
    }
}
