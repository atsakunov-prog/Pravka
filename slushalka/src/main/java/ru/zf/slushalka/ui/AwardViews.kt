package ru.zf.slushalka.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.stats.Awards

/**
 * Награды на экране: плашка «новая награда» сверху (05.12.2026, владелец:
 * «выезжает сверху и там есть: ура или закрыть, чтобы не закрывало много»),
 * значки ступеней в статистике и окно семейства со всеми ступенями.
 */

// ------------------------------------------------------------------ значки

/** Значки, которых нет в `Glyphs`: контуры Material (Apache 2.0) строкой пути. */
private object AwardGlyphs {
    private fun icon(name: String, d: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(addPathNodes(d), fill = SolidColor(Color.Black))
            .build()

    val Flame by lazy {
        icon(
            "Award.Flame",
            "M19.48,12.35c-1.57,-4.08 -7.16,-4.3 -5.81,-10.23c0.1,-0.44 -0.37,-0.78 -0.75,-0.55C9.29,3.71 6.68,8 8.87,13.62" +
                "c0.18,0.46 -0.36,0.89 -0.75,0.59c-1.81,-1.37 -2,-3.34 -1.84,-4.75c0.06,-0.52 -0.62,-0.77 -0.91,-0.34" +
                "C4.69,10.16 4,11.84 4,14.37c0.38,5.6 5.11,7.32 6.81,7.54c2.43,0.31 5.06,-0.14 6.95,-1.87C19.84,18.11 20.6,15.03 19.48,12.35z",
        )
    }
    val Trophy by lazy {
        icon(
            "Award.Trophy",
            "M19,5h-2V3H7v2H5C3.9,5 3,5.9 3,7v1c0,2.55 1.92,4.63 4.39,4.94c0.63,1.5 1.98,2.63 3.61,2.96V19H7v2h10v-2h-4v-3.1" +
                "c1.63,-0.33 2.98,-1.46 3.61,-2.96C19.08,12.63 21,10.55 21,8V7C21,5.9 20.1,5 19,5zM5,8V7h2v3.82C5.84,10.4 5,9.3 5,8z" +
                "M19,8c0,1.3 -0.84,2.4 -2,2.82V7h2V8z",
        )
    }
    val Timer by lazy {
        icon(
            "Award.Timer",
            "M15,1H9v2h6V1zM11,14h2V8h-2V14zM19.03,7.39l1.42,-1.42c-0.43,-0.51 -0.9,-0.99 -1.41,-1.41l-1.42,1.42" +
                "C16.07,4.74 14.12,4 12,4c-4.97,0 -9,4.03 -9,9s4.02,9 9,9s9,-4.03 9,-9C21,10.88 20.26,8.93 19.03,7.39z" +
                "M12,20c-3.87,0 -7,-3.13 -7,-7s3.13,-7 7,-7s7,3.13 7,7S15.87,20 12,20z",
        )
    }
    val Sun by lazy {
        icon(
            "Award.Sun",
            "M6.76,4.84l-1.8,-1.79 -1.41,1.41 1.79,1.79 1.42,-1.41zM4,10.5L1,10.5v2h3v-2zM13,0.55h-2L11,3.5h2L13,0.55z" +
                "M20.45,4.46l-1.41,-1.41 -1.79,1.79 1.41,1.41 1.79,-1.79zM17.24,18.16l1.79,1.8 1.41,-1.41 -1.8,-1.79 -1.4,1.4z" +
                "M20,10.5v2h3v-2h-3zM12,5.5c-3.31,0 -6,2.69 -6,6s2.69,6 6,6 6,-2.69 6,-6 -2.69,-6 -6,-6zM11,22.45h2L13,19.5h-2v2.95z" +
                "M3.55,18.54l1.41,1.41 1.79,-1.8 -1.41,-1.41 -1.79,1.8z",
        )
    }
}

internal fun awardIcon(glyph: String): ImageVector = when (glyph) {
    "books" -> Glyphs.LibraryBooks
    "pages" -> Glyphs.AutoStories
    // У каждого семейства свой значок: огонёк - только серии (05.12.2026).
    "streak" -> AwardGlyphs.Flame
    "flame" -> AwardGlyphs.Trophy
    "days" -> Icons.Filled.DateRange
    "read" -> Glyphs.MenuBook
    "listen" -> Glyphs.Headphones
    "speed" -> Glyphs.Speed
    "tempo" -> Glyphs.FastForward
    "timer" -> AwardGlyphs.Timer
    "brick" -> Glyphs.Bookmark
    "night" -> Glyphs.Bedtime
    "morning" -> AwardGlyphs.Sun
    "kids" -> Glyphs.ChildCare
    else -> AwardGlyphs.Trophy
}

/**
 * Цвет семейства: свой у каждого, как медали в Duolingo, - чтобы значки
 * различались с первого взгляда. На электронной бумаге цвета нет.
 */
private val AWARD_TONES = listOf(
    Color(0xFFE5A23A), Color(0xFFE0662F), Color(0xFF4F8FDB), Color(0xFF3FA66B),
    Color(0xFF9B6BD6), Color(0xFFD65A8C), Color(0xFF2FA7A7), Color(0xFF8C7A3A),
)

private fun toneOf(f: Awards.Family): Color {
    val list = if (f.kids) Awards.KIDS else Awards.OWN
    val i = list.indexOf(f).coerceAtLeast(0)
    return AWARD_TONES[i % AWARD_TONES.size]
}

/** Медаль: круг цветом семейства, значок, ступень римскими снизу. */
@Composable
internal fun AwardMedal(award: Awards.Award, size: Int = 56, eink: Boolean = LocalEink.current) {
    val got = award.level > 0
    val tone = toneOf(award.family)
    val c = MaterialTheme.colorScheme
    val fill = when {
        eink -> if (got) c.onSurface else c.surface
        got -> tone
        else -> c.onSurface.copy(alpha = 0.08f)
    }
    val ink = when {
        eink -> if (got) c.surface else c.onSurface.copy(alpha = 0.45f)
        got -> Color.White
        else -> c.onSurface.copy(alpha = 0.35f)
    }
    // Плашка ступени - на нижнем крае круга, а не на значке: высота строки
    // своя, иначе она наследует 24 sp основного текста и вырастает до
    // середины медали (видно на эмуляторе 05.12.2026).
    Box(Modifier.width(size.dp).height((size * 1.12f).dp)) {
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .size(size.dp)
                .clip(CircleShape)
                .background(fill)
                .then(if (eink || !got) Modifier.border(if (eink) 1.5.dp else 1.dp, c.onSurface.copy(alpha = if (eink) 1f else 0.15f), CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(awardIcon(award.family.glyph), contentDescription = null, tint = ink, modifier = Modifier.size((size * 0.48f).dp))
        }
        if (got) {
            Text(
                Awards.roman(award.level),
                color = if (eink) c.onSurface else tone,
                style = androidx.compose.ui.text.TextStyle(
                    fontSize = (size * 0.2f).sp,
                    lineHeight = (size * 0.24f).sp,
                    fontWeight = FontWeight.Bold,
                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.surface)
                    .border(1.dp, if (eink) c.onSurface else tone, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

/** Число ступени словами: «14 дней», «1,5×», «120 стр. в час». */
internal fun awardValue(f: Awards.Family, v: Double): String = when (f.unit) {
    Awards.Unit.BOOKS -> "${v.toInt()} ${plural(v.toInt(), "книга", "книги", "книг")}"
    Awards.Unit.PAGES -> "${fmtInt(v.toInt())} стр."
    Awards.Unit.HOURS -> if (v < 10) "%.1f ч".format(Locale.forLanguageTag("ru"), v) else "${v.toInt()} ч"
    Awards.Unit.DAYS -> "${v.toInt()} ${plural(v.toInt(), "день", "дня", "дней")}"
    Awards.Unit.MINUTES -> v.toInt().let { m -> if (m < 60) "$m мин" else "${m / 60} ч ${"%02d".format(m % 60)} мин" }
    Awards.Unit.PPH -> "${v.toInt()} стр./ч"
    Awards.Unit.RATE -> "%.2f×".format(Locale.forLanguageTag("ru"), v)
    Awards.Unit.TIMES -> "${v.toInt()} ${plural(v.toInt(), "раз", "раза", "раз")}"
}

private val AWARD_DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("ru"))

private fun dayOf(at: Long): String = AWARD_DAY.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

// ------------------------------------------------------------------ плашка

/**
 * «Новая награда» - выезжает сверху поверх любого экрана и занимает одну
 * строку медали: читать дальше не мешает. «Ура» - медаль подпрыгивает,
 * плашка уходит; «Закрыть» - уходит сразу. Обе отмечают ступень показанной.
 * Несколько ступеней подряд - по одной.
 */
@Composable
fun AwardBanner(app: SlushalkaApp, modifier: Modifier = Modifier) {
    val queue by app.state.awardQueue.collectAsState()
    val head = queue.firstOrNull()
    var shown by remember { mutableStateOf<Awards.Award?>(null) }
    var visible by remember { mutableStateOf(false) }
    val eink = app.state.prefs.collectAsState().value.readerEink
    val bounce = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(head) {
        if (head != null && shown?.key() != head.key()) {
            shown = head
            bounce.snapTo(1f)
            visible = true
        }
    }
    fun dismiss(cheer: Boolean) {
        val a = shown ?: return
        scope.launch {
            if (cheer && !eink) {
                bounce.animateTo(1.35f, tween(160, easing = FastOutSlowInEasing))
                bounce.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
            }
            visible = false
            kotlinx.coroutines.delay(if (eink) 0 else 260)
            app.state.awardShown(a)
            shown = null
        }
    }
    AnimatedVisibility(
        visible = visible && shown != null,
        enter = if (eink) androidx.compose.animation.EnterTransition.None else slideInVertically { -it * 2 },
        exit = if (eink) androidx.compose.animation.ExitTransition.None else slideOutVertically { -it * 2 } + fadeOut(),
        modifier = modifier,
    ) {
        val a = shown ?: return@AnimatedVisibility
        val c = MaterialTheme.colorScheme
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = c.surfaceContainerHigh),
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .then(if (eink) Modifier.border(1.5.dp, c.onSurface, RoundedCornerShape(18.dp)) else Modifier.shadow(10.dp, RoundedCornerShape(18.dp))),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.scale(bounce.value)) { AwardMedal(a, size = 46, eink = eink) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (a.family.kids) "Награда за чтение детям" else "Новая награда").uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.onSurfaceVariant,
                    )
                    Text(
                        "${a.family.title} · ${Awards.roman(a.level)}",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        a.current?.let(a.family.what).orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = c.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    FilledTonalButton(onClick = { dismiss(cheer = true) }) { Text("Ура") }
                    TextButton(onClick = { dismiss(cheer = false) }) { Text("Закрыть") }
                }
            }
        }
    }
}

// --------------------------------------------------------------- статистика

/**
 * Награды в статистике: медали всех семейств сеткой, взятые - цветом, у
 * каждой полоска до следующей ступени. Тап - все ступени семейства с датами.
 */
@Composable
internal fun AwardsGrid(awards: List<Awards.Award>) {
    var open by remember { mutableStateOf<Awards.Award?>(null) }
    val got = awards.sumOf { it.level }
    val total = awards.sumOf { it.family.steps.size }
    Text(
        "Взято ступеней: $got из $total",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(10.dp))
    // Ряды по четыре обычными Row: FlowRow переносит по наименьшей ширине
    // элемента, а у полоски прогресса она 240 dp - и медали вставали по одной
    // в ряд (видно на эмуляторе 05.12.2026).
    awards.chunked(4).forEachIndexed { i, row ->
        if (i > 0) Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        row.forEach { a ->
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { open = a }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AwardMedal(a)
                Spacer(Modifier.height(6.dp))
                Text(
                    a.family.title,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                if (!a.maxed) {
                    LinearProgressIndicator(
                        progress = { a.toNext },
                        modifier = Modifier.fillMaxWidth(0.7f).height(3.dp).clip(CircleShape),
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                    Text(
                        a.next?.let { awardValue(a.family, it) }.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                } else {
                    Text("все ступени", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        // Пустые места в последнем ряду - чтобы медали не растягивались.
        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    open?.let { a -> AwardDialog(a) { open = null } }
}

/** Семейство целиком: какие ступени взяты и когда, сколько до следующей. */
@Composable
private fun AwardDialog(a: Awards.Award, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        icon = { AwardMedal(a, size = 64) },
        title = { Text(a.family.title, textAlign = TextAlign.Center) },
        text = {
            Column {
                Text(
                    "Сейчас: ${awardValue(a.family, a.value)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                a.family.steps.forEachIndexed { i, step ->
                    val at = a.stepsAt.getOrNull(i)
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            Awards.roman(i + 1),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (at != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(36.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(a.family.what(step), style = MaterialTheme.typography.bodySmall)
                            Text(
                                if (at != null) dayOf(at) else "впереди",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Хорошо") } },
    )
}

/** Ни одной награды ещё не видно - что это и откуда возьмутся. */
@Composable
internal fun AwardsHint(kids: Boolean) {
    Text(
        if (kids) "Награды за чтение детям появятся с первыми вечерами: отметь книгу «Читаю детям» в её карточке или в меню читалки."
        else "Награды за чтение - за дочитанные книги (от 90% или отметкой «Прочитано»), страницы, серию дней, скорость и часы с книгой.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
