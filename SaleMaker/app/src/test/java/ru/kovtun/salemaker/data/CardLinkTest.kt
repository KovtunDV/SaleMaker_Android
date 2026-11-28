package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Состояние в связке вендор–модель–состояние: не угадываем, если вариантов несколько. */
class CardLinkTest {

    @Test
    fun `единственное состояние подставляется автоматически`() {
        assertEquals("Рабочее", CardLink.autoCondition(listOf("Рабочее")))
        assertFalse(CardLink.needChoice(listOf("Рабочее")))
    }

    @Test
    fun `несколько состояний — нужен выбор пользователя`() {
        val conds = listOf("Рабочее", "Удовлетворительное", "Дефектное")
        assertNull(CardLink.autoCondition(conds))
        assertTrue(CardLink.needChoice(conds))
        assertEquals(conds, CardLink.choices(conds))
    }

    @Test
    fun `нет состояний — подставлять нечего`() {
        assertNull(CardLink.autoCondition(emptyList()))
        assertFalse(CardLink.needChoice(emptyList()))
    }
}
