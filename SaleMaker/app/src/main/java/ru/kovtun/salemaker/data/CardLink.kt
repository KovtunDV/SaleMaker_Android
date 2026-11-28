package ru.kovtun.salemaker.data

/**
 * Правила связки «вендор → модель → состояние» в карточке записи (чистая логика, покрыта тестами).
 *
 * Состояние не угадывается: если в прайсе для выбранной пары оно одно — подставляем его,
 * если их несколько — предлагаем пользователю выбрать из доступных.
 */
object CardLink {

    /** Единственное доступное состояние или null, если нужно спрашивать пользователя. */
    fun autoCondition(conditions: List<String>): String? =
        if (conditions.size == 1) conditions.first() else null

    /** Нужно ли предлагать выбор состояния (доступно больше одного). */
    fun needChoice(conditions: List<String>): Boolean = conditions.size > 1

    /** Список для окна выбора: как есть, в порядке прайса (Рабочее → Удовлетворительное → Дефектное). */
    fun choices(conditions: List<String>): List<String> = conditions
}
