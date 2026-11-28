package ru.kovtun.salemaker

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Разбор распознанного текста: буква O рядом с цифрой — это ноль.
 * Правило работает для номеров, где OCR путает 0 и O.
 */
class SerialLetterOTest {

    @Test
    fun `O между цифрами превращается в ноль`() {
        assertEquals("102", fixLetterO("1O2"))
        assertEquals("701790930950R", fixLetterO("70179O93095OR"))
    }

    @Test
    fun `O с цифрой справа или слева становится нулём`() {
        assertEquals("0123", fixLetterO("O123"))
        assertEquals("MX4210", fixLetterO("MX421O"))
        assertEquals("10", fixLetterO("1O"))
    }

    @Test
    fun `одиночная буква O остаётся буквой`() {
        assertEquals("O", fixLetterO("O"))
        assertEquals("ABC", fixLetterO("ABC"))
        assertEquals("MO", fixLetterO("MO"))
        assertEquals("OM", fixLetterO("OM"))
    }

    @Test
    fun `цепочка O рядом с цифрой тоже превращается`() {
        assertEquals("002", fixLetterO("OO2"))
        assertEquals("1000", fixLetterO("1OOO"))
        assertEquals("1002", fixLetterO("1OO2"))
    }

    @Test
    fun `другие буквы не меняются`() {
        assertEquals("X1023X", fixLetterO("X1O23X"))   // O справа от цифры — тоже ноль
        assertEquals("1О2", fixLetterO("1О2"))   // кириллическая О — не наша буква, её заменяет нормализация
    }
}
