package ru.zf.pravka

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import ru.zf.pravka.data.DelaSync
import ru.zf.pravka.data.Profile
import ru.zf.pravka.data.Settings
import ru.zf.pravka.trigger.FamilyTiles
import ru.zf.pravka.ui.Glyphs
import ru.zf.pravka.ui.PaperButton
import ru.zf.pravka.ui.PaperCard
import ru.zf.pravka.ui.PaperField
import ru.zf.pravka.ui.PaperHint
import ru.zf.pravka.ui.PaperSlider
import ru.zf.pravka.ui.ScreenPad
import ru.zf.pravka.ui.Segments
import ru.zf.pravka.ui.StatusDot
import ru.zf.pravka.ui.scrollFade
import ru.zf.pravka.ui.scanQr

/**
 * Весь экран Правки семьи (11.12.2026, `docs/family.md`). Владелец: «апп только правки… чтобы она сбоку висела у
 * всей семьи без всех остальных сервисов». Вкладок, Ковчега и настроек нет: пять шагов до работающей кнопки с пером —
 * дом, имя, микрофон, кнопка, уведомления, — а под ними размер кнопки и обновление. Всё остальное делает служба кнопки, как у владельца:
 * слова — с домашнего компа (Гига), запас — Google, чистка — Claude ключом дома (`/api/claude` Дел).
 *
 * Экран написан для человека, который видит его один раз — при установке, — поэтому каждый шаг говорит, готов ли
 * он, и одной кнопкой чинит то, что не готово.
 */
@Composable
internal fun FamilyScreen(
    app: PravkaApp,
    serviceEnabled: Boolean,
    notifEnabled: Boolean,
    /** Растёт на каждом возврате в приложение: разрешения выдаются на системных экранах. */
    resumeTick: Int,
    /** Просьбы плитки «Обновить Правку» в шторке: больше нуля — карточка обновления сверху и проверка сама. */
    updateRequest: Int = 0,
    onFixNotifications: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val context = LocalContext.current
    val link by app.delaSync.link.collectAsState()
    val profile by app.profileStore.flow.collectAsState()

    var micAsked by remember { mutableStateOf(0) }
    val micOk = remember(resumeTick, micAsked) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micAsked++ }

    var tilesAsked by remember { mutableStateOf(0) }
    // Каких плиток нет в шторке — словами, как на самих плитках («Обновить», «Правка»).
    val tilesMissing = remember(resumeTick, tilesAsked) {
        FamilyTiles.ALL.filterNot { FamilyTiles.added(context, it.cls) }.map { "«" + it.short + "»" }
    }
    val tilesOk = tilesMissing.isEmpty()

    // С плитки в шторке — к началу экрана: там встаёт карточка обновления, а экран мог остаться прокрученным.
    val scroll = rememberScrollState()
    LaunchedEffect(updateRequest) { if (updateRequest > 0) scroll.animateScrollTo(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .scrollFade(scroll)
            .verticalScroll(scroll)
            .padding(ScreenPad.Padding),
        verticalArrangement = Arrangement.spacedBy(ScreenPad.Gap),
    ) {
        Text("Правка", style = MaterialTheme.typography.headlineMedium)
        if (updateRequest > 0) UpdateNowCard(app, autoRun = updateRequest)
        PaperHint(
            "Кнопка с пером висит сбоку экрана. Нажми и говори — текст сам встанет в поле, где стоит курсор, " +
                "уже причёсанный: с точками, запятыми и без «ээ». Нажми ещё раз — готово.",
        )

        HomeStep(app, link)
        NameStep(app, profile, link)

        PaperCard(label = "3. Микрофон") {
            StepLine(micOk, if (micOk) "Микрофон разрешён" else "Правке нужен микрофон — иначе нечего слушать")
            if (!micOk) {
                PaperButton(
                    "Разрешить микрофон",
                    onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) },
                    icon = Glyphs.Mic,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        PaperCard(label = "4. Кнопка на экране") {
            StepLine(serviceEnabled, if (serviceEnabled) "Кнопка включена" else "Кнопка ещё не включена")
            if (!serviceEnabled) {
                PaperHint("Откроются «Спец. возможности»: найди там «Правка» и включи переключатель.")
                PaperButton(
                    "Открыть спец. возможности",
                    onClick = onOpenAccessibilitySettings,
                    icon = Glyphs.Check,
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    // Android 13+ закрывает спецвозможности приложениям не из магазина: переключатель серый, пока
                    // в сведениях о приложении не нажать «Разрешить ограниченные настройки».
                    PaperHint(
                        "Переключатель серый и пишет про ограниченную настройку? Открой сведения о Правке, " +
                            "нажми ⋮ в правом верхнем углу и выбери «Разрешить ограниченные настройки», " +
                            "потом вернись сюда.",
                    )
                    PaperButton(
                        "Открыть сведения о Правке",
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                        .setData(Uri.parse("package:${context.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        PaperCard(label = "5. Уведомления") {
            StepLine(notifEnabled, if (notifEnabled) "Уведомления разрешены" else "Без них Правка не скажет, если что-то пошло не так")
            if (!notifEnabled) {
                PaperButton("Разрешить уведомления", onClick = onFixNotifications, icon = Glyphs.Bell, modifier = Modifier.fillMaxWidth())
            }
        }

        PaperCard(label = "6. Шторка") {
            StepLine(
                tilesOk,
                when {
                    tilesOk -> "Плитки «Обновить» и «Правка» в шторке. «Правка» горит — кнопка на экране, нажмёшь — спрячется на 30 минут"
                    tilesMissing.size == 1 -> "В шторке нет плитки ${tilesMissing[0]}"
                    else -> "В шторке пока нет плиток Правки: «Обновить» и «Правка» (спрятать и вернуть кнопку)"
                },
            )
            if (!tilesOk) {
                if (FamilyTiles.canAsk) {
                    PaperButton(
                        "Добавить в шторку",
                        onClick = {
                            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                                .filterIsInstance<android.app.Activity>().firstOrNull()
                                ?.let { a -> FamilyTiles.askAll(a) { tilesAsked++ } }
                        },
                        icon = Glyphs.Check,
                        primary = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PaperHint("Телефон спросит про каждую плитку — нажми «Добавить плитку».")
                } else {
                    PaperHint(
                        "Опусти шторку до конца, нажми карандаш и перетащи «Обновить» и «Кнопка Правки» наверх, " +
                            "к остальным плиткам.",
                    )
                }
            }
        }

        ButtonCard(app)

        if (updateRequest == 0) UpdateNowCard(app)

        PaperHint(
            "Правка ${BuildConfig.VERSION_NAME}. Слова слушает домашний компьютер, если он не отвечает — Google. " +
                "Причёсывает Claude через дом: ключей в телефоне нет. Обновления приходят сами вместе с большой Правкой.",
        )
    }
}

/**
 * Размер и прозрачность кнопки с пером (владелец, 11.12.2026: «в настройках сделать размер кнопки», потом «и
 * прозрачность кнопки ползунком»). Те же настройки, что у владельца в «Кнопках», и те же пределы: служба кнопки
 * слушает их сама и меняет кнопку на лету. Вместо «dp» — слова: родным единицы экрана ничего не говорят.
 *
 * У владельца ползунок — «непрозрачность в покое» (`fab_alpha`, 0,15–1). Здесь он назван как просили —
 * «Прозрачность» — и идёт в ту же сторону, что слово: вправо — прозрачнее. В базе то же `fab_alpha = 1 − прозрачность`.
 */
@Composable
private fun ButtonCard(app: PravkaApp) {
    val size by app.settings.fabSizeFlow.collectAsState(initial = Settings.FAB_SIZE_DEFAULT)
    var slider by remember(size) { mutableStateOf(size.toFloat()) }
    val alpha by app.settings.fabAlphaFlow.collectAsState(initial = Settings.FAB_ALPHA_DEFAULT)
    var clear by remember(alpha) { mutableStateOf(1f - alpha) }
    PaperCard(label = "Кнопка") {
        PaperSlider(
            title = "Размер кнопки",
            valueText = sizeWord(slider.toInt()),
            value = slider,
            onValueChange = { slider = it },
            onValueChangeFinished = { app.appScope.launch { app.settings.setFabSize(slider.toInt()) } },
            valueRange = 36f..72f,
        )
        PaperSlider(
            title = "Прозрачность",
            valueText = "${(clear * 100).roundToInt()} %",
            value = clear,
            onValueChange = { clear = it },
            onValueChangeFinished = { app.appScope.launch { app.settings.setFabAlpha(1f - clear) } },
            valueRange = 0f..0.85f,
        )
        PaperHint(
            "Кнопка на экране станет такой, когда отпустишь ползунок. Прозрачная она, пока ждёт; когда слушает " +
                "или причёсывает — яркая. Двигать её — пальцем, куда удобно.",
        )
    }
}

private fun sizeWord(dp: Int): String = when {
    dp < 44 -> "маленькая"
    dp < 54 -> "обычная"
    dp < 64 -> "крупная"
    else -> "очень крупная"
}

/** Строка состояния шага: точка и слова. */
@Composable
private fun StepLine(ok: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
        StatusDot(ok)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Дом: QR из `python -m pravka_dela pair` на компе Саши или та же строка текстом — её можно прислать родным
 * в мессенджере, когда они не рядом. Подключение даёт сразу три вещи: Гигу (`api/asr`), чистку (`api/claude`) и имя.
 */
@Composable
private fun HomeStep(app: PravkaApp, link: DelaSync.Link?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var paste by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun connect(text: String) {
        val pair = DelaSync.parsePairing(text)
        if (pair == null) {
            error = "Это не строка подключения: она начинается с pravka-dela:"
            return
        }
        busy = true
        error = null
        scope.launch {
            val r = app.delaSync.connect(pair.first, pair.second)
            busy = false
            r.onSuccess { l ->
                paste = ""
                app.eventLog.add("семья: подключена к дому как ${l.name}")
                // Имя — из Дел: Саша уже назвал человека, когда заводил его. Род спросит шаг «Как обращаться».
                if (app.profileStore.current == null) {
                    withContext(Dispatchers.IO) {
                        runCatching { app.profileStore.save(Profile(Profile.idFor(l.name), l.name, false, emptySet())) }
                    }
                }
            }.onFailure { e -> error = "Не подключилось: ${e.message ?: e.javaClass.simpleName}" }
        }
    }

    PaperCard(label = "1. Дом") {
        StepLine(link != null, if (link != null) "Подключена к дому · ${link.name}" else "Не подключена — попроси у Саши QR или строку")
        if (link == null) {
            PaperButton(
                if (busy) "Подключаю…" else "Сканировать QR",
                onClick = { scanQr(context, onFail = { error = it }) { connect(it) } },
                icon = Glyphs.Barcode,
                primary = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            PaperField(
                value = paste,
                onValueChange = { paste = it },
                label = "или вставь строку подключения",
                placeholder = "pravka-dela:{…}",
                singleLine = false,
                maxLines = 3,
            )
            if (paste.isNotBlank()) {
                PaperButton("Подключить", onClick = { connect(paste) }, enabled = !busy, modifier = Modifier.fillMaxWidth())
            }
        }
        error?.let { PaperHint(it, MaterialTheme.colorScheme.error) }
    }
}

/** Имя и род: чистка пишет «я сделала» или «я сделал» и знает, чью речь причёсывает. */
@Composable
private fun NameStep(app: PravkaApp, profile: Profile?, link: DelaSync.Link?) {
    val scope = rememberCoroutineScope()
    var name by remember(profile?.name, link?.name) { mutableStateOf(profile?.name ?: link?.name.orEmpty()) }
    var female by remember(profile?.female) { mutableStateOf(profile?.female ?: false) }
    val saved = profile != null && profile.name == name.trim() && profile.female == female

    PaperCard(label = "2. Как к тебе обращаться") {
        StepLine(profile != null, if (profile != null) "${profile.name} · ${if (profile.female) "она" else "он"}" else "Правка ещё не знает, кто ты")
        PaperField(value = name, onValueChange = { name = it }, label = "Имя")
        Segments(listOf("он", "она"), if (female) 1 else 0, { female = it == 1 }, Modifier.fillMaxWidth())
        if (!saved && name.isNotBlank()) {
            PaperButton(
                "Сохранить",
                onClick = {
                    val n = name.trim()
                    val p = Profile(profile?.id ?: Profile.idFor(n), n, female, emptySet())
                    scope.launch(Dispatchers.IO) { runCatching { app.profileStore.save(p) } }
                },
                primary = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
