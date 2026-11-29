package ru.zf.slushalka.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.player.Listening

/**
 * Мини-плеер внизу полки и карточки книги (29.11.2026): что звучит, пауза,
 * абзац назад и вперёд, глава назад и вперёд - «всё как в аудиокниге».
 * Тап по названию - туда, где эта книга живёт: плеер записи или читалка.
 * Крестик - замолчать и убрать полоску.
 */
@Composable
fun MiniPlayer(
    app: SlushalkaApp,
    onOpen: (Listening.Now) -> Unit,
    modifier: Modifier = Modifier,
    /** Читалка (29.11.2026): тот же плеер внизу книги; крестик и пуск - со своими поправками. */
    onClose: (() -> Unit)? = null,
    onPlayPause: (() -> Unit)? = null,
) {
    val now by app.listening.now.collectAsState()
    val n = now ?: return
    val prefs by app.state.prefs.collectAsState()
    val eink = prefs.readerEink
    val c = MaterialTheme.colorScheme
    val book = app.state.bookById(n.bookId)
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = c.surfaceContainerHigh,
        contentColor = c.onSurface,
        shadowElevation = if (eink) 0.dp else 6.dp,
        border = if (eink) BorderStroke(1.dp, c.outline) else null,
    ) {
        Column {
            // Сколько пройдено - тонкой чертой сверху, как у плееров на полке.
            Box(Modifier.fillMaxWidth().height(3.dp).background(c.outlineVariant.copy(alpha = 0.5f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(n.share.coerceIn(0f, 1f)).background(c.primary))
            }
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(n) }.padding(start = 10.dp, top = 8.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (book != null) {
                    CoverTile(app, book, Modifier.width(34.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(4.dp)))
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (n.retell > 0) "${shownTitle(n.title)}" else shownTitle(n.title),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        n.line,
                        style = MaterialTheme.typography.labelSmall,
                        color = c.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { onClose?.invoke() ?: app.listening.close() }) {
                    Icon(Icons.Default.Close, contentDescription = "Остановить и убрать", tint = c.onSurfaceVariant)
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MiniKey(Glyphs.SkipPrevious, "Глава назад", "глава", enabled = n.chapters) { app.listening.chapter(-1) }
                MiniKey(Glyphs.FastRewind, if (n.paragraphs) "Абзац назад" else "15 секунд назад", if (n.paragraphs) "абзац" else "15 с") {
                    app.listening.paragraph(-1)
                }
                PlayPauseButton(n.playing || n.loading, size = 44.dp) { onPlayPause?.invoke() ?: app.listening.playPause() }
                MiniKey(Glyphs.FastForward, if (n.paragraphs) "Абзац вперёд" else "15 секунд вперёд", if (n.paragraphs) "абзац" else "15 с") {
                    app.listening.paragraph(+1)
                }
                MiniKey(Glyphs.SkipNext, "Глава вперёд", "глава", enabled = n.chapters) { app.listening.chapter(+1) }
            }
        }
    }
}

/** Кнопка мини-плеера: значок и подпись под ним - на ходу понятно без угадывания. */
@Composable
private fun MiniKey(icon: ImageVector, description: String, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val tint = if (enabled) c.onSurface else c.onSurfaceVariant.copy(alpha = 0.35f)
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}
