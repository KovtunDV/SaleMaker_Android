package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Полнота карточки: обязательность берётся строго из чек-листа типа оборудования,
 * исключение — связка «вендор → модель → состояние» (настройка приложения приоритетнее).
 */
class CompletenessTest {

    /** Конфигурация как в боевом пакете: у «ПК» фото 3 обязательное, у «Монитора» — нет. */
    private val config: ConfigParser.Config = ConfigParser.parse(
        """
        checklists:
          ПК:
            checklist_start_column: 57
            photo_slots:
            - slot: 1
              excel_column: AF
              required: true
            - slot: 2
              excel_column: AG
              required: true
            - slot: 3
              excel_column: AH
              required: true
            fields:
            - id: manufacturer
              label: Производитель
              required: true
            - id: model
              label: Модель
              required: true
            - id: counter
              label: Счётчик
              required: true
          Монитор:
            checklist_start_column: 71
            photo_slots:
            - slot: 1
              excel_column: AF
              required: true
            - slot: 2
              excel_column: AG
              required: true
            - slot: 3
              excel_column: AH
              required: false
            fields:
            - id: manufacturer
              label: Производитель
              required: true
            - id: model
              label: Модель
              required: true
            - id: diagonal
              label: Диагональ
              required: false
        """.trimIndent()
    )

    private fun record(
        serial: String = "A123456",
        type: String = "ПК",
        vendor: String = "HP",
        model: String = "M404",
        condition: String = "Рабочее",
        counter: String = "1000",
        photos: Map<Int, PhotoFile> = mapOf(
            1 to PhotoFile(1, "a.jpg", 10),
            2 to PhotoFile(2, "b.jpg", 10),
            3 to PhotoFile(3, "c.jpg", 10),
        ),
    ) = Record(
        id = "r1",
        registry = "reg",
        serial = serial,
        pp = "",
        type = type,
        name = "",
        inv = "",
        checklist = mutableMapOf(
            "manufacturer" to vendor,
            "model" to model,
            "counter" to counter,
        ),
        condition = condition,
        price = "1000",
        photos = photos.toMutableMap(),
    )

    @Test
    fun `полная карточка не имеет проблем`() {
        assertEquals(emptyList<String>(), Completeness.problems(record(), config))
        assertTrue(Completeness.isComplete(record(), config))
    }

    @Test
    fun `связка вендор-модель-состояние обязательна`() {
        val problems = Completeness.problems(record(vendor = "", model = "", condition = ""), config)
        assertTrue(problems.any { it.contains("вендор") })
        assertTrue(problems.any { it.contains("модель") })
        assertTrue(problems.any { it.contains("состояние") })
    }

    @Test
    fun `связка не проверяется, если требование снято`() {
        val rec = record(vendor = "", model = "", condition = "")
        val problems = Completeness.problems(rec, config, chainRequired = false)
        assertFalse(problems.any { it.contains("вендор") })
        assertFalse(problems.any { it.contains("модель") })
        assertFalse(problems.any { it.contains("состояние") })
    }

    @Test
    fun `обязательное поле чек-листа попадает в список`() {
        val problems = Completeness.problems(record(counter = ""), config)
        assertTrue(problems.any { it.contains("Счётчик") })
    }

    @Test
    fun `обязательное фото проверяется, необязательное нет`() {
        val withoutPhoto = Completeness.problems(record(photos = emptyMap()), config)
        assertTrue(withoutPhoto.any { it.contains("фото 1") })
        assertTrue(withoutPhoto.any { it.contains("фото 2") })
        assertTrue(withoutPhoto.any { it.contains("фото 3") })
    }

    /** Главное правило: у «Монитор» фото 3 необязательное, у «ПК» — обязательное. */
    @Test
    fun `обязательность фото берётся из чек-листа типа оборудования`() {
        val monitor = record(
            type = "Монитор",
            photos = mapOf(1 to PhotoFile(1, "a.jpg", 10), 2 to PhotoFile(2, "b.jpg", 10)),
        )
        val monitorProblems = Completeness.problems(monitor, config)
        assertEquals(emptyList<String>(), monitorProblems)

        val pc = record(
            type = "ПК",
            photos = mapOf(1 to PhotoFile(1, "a.jpg", 10), 2 to PhotoFile(2, "b.jpg", 10)),
        )
        assertTrue(Completeness.problems(pc, config).any { it.contains("фото 3") })
    }

    /** Слоты фото для типа: свои у чек-листа, иначе общие. */
    @Test
    fun `photoSlotsFor отдаёт слоты своего чек-листа`() {
        val pcSlots = config.photoSlotsFor("ПК")
        val monitorSlots = config.photoSlotsFor("Монитор")
        assertEquals(listOf(true, true, true), pcSlots.map { it.required })
        assertEquals(listOf(true, true, false), monitorSlots.map { it.required })
        // неизвестный тип — общие слоты (первый чек-лист, где они заданы)
        assertEquals(config.photoSlots, config.photoSlotsFor("Неизвестный тип"))
        assertEquals(listOf(true, true, true), config.photoSlotsFor(null).map { it.required })
    }

    @Test
    fun `режим связки из настроек приложения имеет приоритет`() {
        // конфигурация требует связку (manufacturer и model обязательны)
        assertTrue(Completeness.chainRequired(Completeness.CHAIN_CONFIG, config, "ПК"))
        assertTrue(Completeness.chainRequired(Completeness.CHAIN_ON, config, "ПК"))
        assertFalse(Completeness.chainRequired(Completeness.CHAIN_OFF, config, "ПК"))
    }

    @Test
    fun `если настройка не задана, связка определяется конфигурацией`() {
        val soft = ConfigParser.parse(
            """
            checklists:
              Принтер:
                fields:
                - id: manufacturer
                  label: Производитель
                  required: false
                - id: model
                  label: Модель
                  required: false
            """.trimIndent()
        )
        assertFalse(Completeness.chainRequired(Completeness.CHAIN_CONFIG, soft, "Принтер"))
        assertFalse(Completeness.chainRequired(Completeness.CHAIN_CONFIG, null, "Принтер"))
        assertFalse(Completeness.chainRequired(Completeness.CHAIN_CONFIG, config, "Неизвестный тип"))
    }

    @Test
    fun `реестр фильтрует только неполные карточки`() {
        val good = record()
        val bad = record(serial = "B000001", model = "")
        val incomplete = Completeness.incomplete(listOf(good, bad), config)
        assertEquals(1, incomplete.size)
        assertEquals("B000001", incomplete.first().first.serial)
        assertTrue(incomplete.first().second.isNotEmpty())
    }

    @Test
    fun `режим связки учитывается при проверке реестра`() {
        val noChain = record(serial = "C000001", vendor = "", model = "", condition = "")
        assertEquals(1, Completeness.incomplete(listOf(noChain), config) { true }.size)
        assertEquals(0, Completeness.incomplete(listOf(noChain), config) { false }.size)
    }

    @Test
    fun `без номера и типа карточка тоже неполная`() {
        val problems = Completeness.problems(record(serial = "").copy(type = ""), config)
        assertTrue(problems.any { it.contains("серийного номера") })
        assertTrue(problems.any { it.contains("тип") })
    }
}
