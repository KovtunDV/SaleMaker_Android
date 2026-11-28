package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Разбор config.yaml комплекта: стартовые колонки чек-листов. */
class ConfigChecklistColumnTest {

    private fun config(startPrinter: String, startPc: String): ConfigParser.Config =
        ConfigParser.parse(
            """
            checklists:
              Принтер/МФУ/сканер:
                checklist_start_column: $startPrinter
                fields:
                - id: manufacturer
                  label: Производитель
                - id: model
                  label: Модель
              ПК:
                checklist_start_column: $startPc
                aliases: [Ноутбук]
                fields:
                - id: manufacturer
                  label: Производитель
            """.trimIndent()
        )

    @Test
    fun `колонка чек-листа буквой CA разбирается как 79`() {
        val cfg = config("CA", "57")
        assertEquals(79, cfg.checklists["Принтер/МФУ/сканер"]!!.startColumn)
        assertEquals(57, cfg.checklists["ПК"]!!.startColumn)
    }

    @Test
    fun `числовая колонка остаётся числом`() {
        val cfg = config("80", "57")
        assertEquals(80, cfg.checklists["Принтер/МФУ/сканер"]!!.startColumn)
    }

    @Test
    fun `буква A это первая колонка`() {
        val cfg = config("A", "B")
        assertEquals(1, cfg.checklists["Принтер/МФУ/сканер"]!!.startColumn)
        assertEquals(2, cfg.checklists["ПК"]!!.startColumn)
    }

    @Test
    fun `чек-лист находится по псевдониму типа`() {
        val cfg = config("CA", "57")
        assertEquals("ПК", cfg.checklistFor("Ноутбук")?.name)
        assertEquals("Принтер/МФУ/сканер", cfg.checklistFor("Принтер/МФУ/сканер")?.name)
    }
}
