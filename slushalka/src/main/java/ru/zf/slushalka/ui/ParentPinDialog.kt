package ru.zf.slushalka.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Окно родительского кода (29.11.2026): цифры кнопками в самом окне. На Boox
 * системная клавиатура выскакивает не всегда (так было в Genius), а цифр
 * в коде немного. [onPin] - проверка: null - верно, окно закрывает вызвавший;
 * иначе строка ошибки под точками.
 */
@Composable
fun ParentPinDialog(
    title: String = "Введите код родительского доступа",
    note: String? = "Claude тратит деньги, поэтому вопросы к нему - по коду. Верный код открывает Claude на 15 минут.",
    onPin: suspend (String) -> String?,
    onCancel: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    val eink = LocalEink.current

    fun submit() {
        if (pin.isEmpty() || busy) return
        busy = true
        scope.launch {
            val err = onPin(pin)
            busy = false
            if (err != null) {
                error = err
                pin = ""
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text(title) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                }
                // Точки вместо цифр: код вводит взрослый, а ребёнок рядом.
                Text(
                    if (pin.isEmpty()) "· · · ·" else "●".repeat(pin.length),
                    fontSize = 26.sp,
                    letterSpacing = 6.sp,
                    color = if (pin.isEmpty()) c.onSurfaceVariant else c.onSurface,
                )
                Text(
                    when {
                        busy -> "Проверяю…"
                        error != null -> error!!
                        else -> " "
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error != null && !busy) c.error else c.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                )
                val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", ""))
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { k ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .then(
                                        if (k.isEmpty()) Modifier
                                        else Modifier
                                            .border(if (eink) 1.5.dp else 1.dp, c.outline, RoundedCornerShape(14.dp))
                                            .clickable(enabled = !busy) {
                                                error = null
                                                if (k == "⌫") pin = pin.dropLast(1)
                                                else if (pin.length < 8) pin += k
                                            }
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (k.isNotEmpty()) Text(k, fontSize = 22.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { submit() }, enabled = pin.isNotEmpty() && !busy) { Text("Готово") }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !busy) { Text("Отмена") }
        },
    )
}
