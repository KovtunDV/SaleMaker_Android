package ru.kovtun.salemaker

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.kovtun.salemaker.data.Util

/*
 * Режим поиска и столбцы поиска — одинаковые элементы во всей программе.
 *
 * Основная настройка живёт в «Настройки → Приложение» (режим поиска и столбцы справочника),
 * а чекбокс и чипы на экранах — быстрое переключение этой же настройки: состояние общее.
 */

/** Компактный чекбокс «Жёсткий» — быстрый доступ к настройке режима поиска. */
@Composable
fun SearchModeCheckbox(
    mode: String,
    onMode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = mode == Util.SEARCH_HARD,
            onCheckedChange = { hard -> onMode(if (hard) Util.SEARCH_HARD else Util.SEARCH_SOFT) },
            modifier = Modifier.size(24.dp)
        )
        Text("Жёсткий", fontSize = 10.sp, color = Color(0xFF8FA6C4))
    }
}

/** Компактный чип столбца поиска: включён — заливка, выключен — контур. */
@Composable
fun SearchChip(selected: Boolean, text: String, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text(text, fontSize = 10.sp)
        }
    } else {
        OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text(text, fontSize = 10.sp)
        }
    }
}

/**
 * Настроенные столбцы поиска: тап по чипу включает или выключает столбец.
 * Порядок чипов = порядок поиска, заданный в настройках приложения.
 */
@Composable
fun SearchColumnsRow(
    active: List<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val columns = remember { Util.searchColumns(context) }
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        columns.forEach { key ->
            SearchChip(selected = key in active, text = Util.searchColumnLabel(key)) { onToggle(key) }
        }
    }
}
