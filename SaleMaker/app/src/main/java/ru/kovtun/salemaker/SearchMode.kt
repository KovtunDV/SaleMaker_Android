package ru.kovtun.salemaker

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.kovtun.salemaker.data.Util

/**
 * Переключатель режима поиска по справочнику — одинаковый во всех окнах поиска.
 *
 * «Мягкий» — по вхождению части введённого значения, «Жёсткий» — только полное совпадение.
 * Выбранный режим сохраняется в настройках приложения.
 */
@Composable
fun SearchModeRow(
    mode: String,
    onMode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Поиск:", fontSize = 11.sp, color = Color(0xFF8FA6C4))
        if (mode == Util.SEARCH_SOFT) {
            Button(
                onClick = { },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) { Text("Мягкий (по части)", fontSize = 10.sp) }
        } else {
            OutlinedButton(
                onClick = { onMode(Util.SEARCH_SOFT) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) { Text("Мягкий (по части)", fontSize = 10.sp) }
        }
        if (mode == Util.SEARCH_HARD) {
            Button(
                onClick = { },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) { Text("Жёсткий (точно)", fontSize = 10.sp) }
        } else {
            OutlinedButton(
                onClick = { onMode(Util.SEARCH_HARD) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) { Text("Жёсткий (точно)", fontSize = 10.sp) }
        }
    }
}
