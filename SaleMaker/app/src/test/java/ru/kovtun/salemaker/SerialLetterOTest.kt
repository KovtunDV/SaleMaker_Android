package ru.kovtun.salemaker

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Разбор распознанного текста: буква O — это ноль только во второй половине номера.
 *
 * Первая половина (позиции 1..N/2): прежнее правило — O рядом с цифрой становится нулём,
 * одиночная O остаётся буквой (буквенный префикс).
 * Вторая половина (позиции N/2+1..N): любая O — всегда ноль.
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
    fun `буквенный префикс сохраняется`() {
        assertEquals("O", fixLetterO("O"))
        assertEquals("ABC", fixLetterO("ABC"))
        assertEquals("OM", fixLetterO("OM"))
        // префикс в первой половине: O рядом с буквой остаётся буквой
        assertEquals("OMX421", fixLetterO("OMX421"))
        assertEquals("OAB1234", fixLetterO("OAB1234"))
    }

    @Test
    fun `во второй половине любая O становится нулём`() {
        // 6 символов: первая половина — позиции 1..3, вторая — 4..6
        assertEquals("AB1203", fixLetterO("AB12O3"))
        assertEquals("M0", fixLetterO("MO"))
        assertEquals("701790930950R", fixLetterO("70179O93O95OR"))
    }

    @Test
    fun `цепочка O рядом с цифрой тоже превращается`() {
        assertEquals("002", fixLetterO("OO2"))
        assertEquals("1000", fixLetterO("1OOO"))
        assertEquals("1002", fixLetterO("1OO2"))
    }

    @Test
    fun `другие буквы не меняются`() {
        assertEquals("X1023X", fixLetterO("X1O23X"))
        assertEquals("1О2", fixLetterO("1О2"))   // кириллическая О — её заменяет нормализация
    }
}
