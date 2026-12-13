package ru.zf.slushalka.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.dataStore by preferencesDataStore(name = "slushalka")

/**
 * Настройки одним снимком.
 *
 * DataStore асинхронный, а спрашивают его в том числе из тика плеера и из
 * службы - там `runBlocking` был бы заиканием звука. Поэтому весь набор
 * держится готовым снимком в [flow], а [now] отдаёт его без ожидания.
 */
class Settings(private val context: Context, scope: CoroutineScope) {

    data class Prefs(
        /** false - DataStore ещё не ответил, значения ниже пока заводские. */
        val loaded: Boolean = false,
        val apiKey: String = "",
        // Дерево SAF, выбранное системным пикером: главная папка библиотеки.
        // Сюда ложатся книги из каталога и папка синхронизации `_Слушалка`.
        val libraryUri: String = "",
        // Ещё папки с книгами: карта памяти, папка другого приложения, то, что
        // синхронизирует с облаком сторонняя программа. Читаются наравне с
        // главной, но ничего в них не пишется, кроме файлов у самих книг.
        val libraryExtra: List<String> = emptyList(),
        // Чьё это устройство - имя дорожки в синхронизации позиций.
        val profile: String = "",
        val skipSec: Int = 10,
        val speed: Float = 1.0f,
        val speakAnswers: Boolean = false,
        val pauseWhileAsking: Boolean = true,
        // Запас против спойлера: сколько минут аудио отступить назад от
        // расчётного места, прежде чем резать текст. Привязка приблизительная,
        // и ошибаться она должна в сторону уже услышанного.
        val spoilerMarginSec: Int = 120,
        val autoRewind: Boolean = true,
        val syncPositions: Boolean = true,
        // Через сколько часов паузы предлагать пересказ «что было в прошлый раз».
        val recapAfterHours: Int = 8,
        val skipSilence: Boolean = false,
        // Читалка.
        val readerFont: String = FONT_BOOK,
        val readerSize: Int = 19,
        val readerLineHeight: Float = 1.5f,
        val readerMargin: Int = 20,
        val readerJustify: Boolean = true,
        val readerTheme: String = THEME_AUTO,
        val readerKeepAwake: Boolean = true,
        /** true - листание постранично, false - обычная прокрутка. */
        val readerPaged: Boolean = false,
        // Вид страницы: читалка рисует не белый лист, а верхнюю страницу книги -
        // со стопкой под ней, сгибом у корешка и светом (см. BookPage.kt).
        val readerPageStyle: String = PAGE_VOLUME,
        /** Как уходит страница при листании; в прокрутке ни при чём. */
        val readerPageTurn: String = TURN_DECK,
        /** Разворот из двух страниц: по ширине экрана, всегда или никогда. */
        val readerSpread: String = SPREAD_AUTO,
        // Вид карточки. Каждый слой со своим тумблером - как у плашек Правки:
        // владелец хочет крутить объём, а не получать его готовым.
        /** Поле от края экрана: сколько стола видно вокруг страницы. */
        val readerCardMargin: Int = 10,
        val readerShadow: String = SHADOW_SOFT,
        val readerBevel: Boolean = true,
        val readerSheen: Boolean = true,
        val readerGrain: Boolean = true,
        /** Насколько стол темнее бумаги. */
        val readerTable: Float = TABLE_MID,
        /**
         * Просвет с оборота: печать соседней страницы проступает сквозь бумагу
         * зеркально, как в настоящей книге. Владелец увидел это случайно, на
         * растворении страницы, и попросил сделать постоянным - с силой и
         * выключателем.
         */
        val readerBleed: Boolean = true,
        /** Сила просвета, 0..1. */
        val readerBleedLevel: Float = BLEED_MID,
        /**
         * Как переворачивается лист в книжном виде: растворяется на месте или
         * загибается под пальцем (шейдер, Android 13+; ниже - растворение).
         */
        val readerBookTurn: String = BOOK_TURN_CURL,
        /**
         * Обрез снизу: книга чуть наклонена от себя, и под страницами виден
         * торец блока - стопка страниц, ныряющих в сгиб у корешка.
         */
        val readerBookTilt: Boolean = true,
        /** Ляссе: ленточка-закладка из корешка, лежит на торце и свисает с книги. */
        val readerBookRibbon: Boolean = true,
        /** Колонтитул в нижнем углу страницы: номер, процент, оба или ничего. */
        val readerFooter: String = FOOTER_BOOK,
        /** Переносы: без них выключка по ширине рвёт строку дырами. */
        val readerHyphens: Boolean = true,
        /**
         * Книжные поля: внутреннее, верхнее, внешнее и нижнее в пропорции
         * 2:3:4:6, как в каноне Ван де Граафа. Размер задаёт «поле от края»,
         * канон - только пропорцию: у бумажного разворота поля вдвое больше,
         * и на экране такие съели бы полполосы.
         */
        val readerCanon: Boolean = true,
        /** Первые слова главы капителью, первый абзац без отступа. */
        val readerSmallCaps: Boolean = true,
        /** Типограф: тире, неразрывные пробелы после коротких слов. */
        val readerTypograph: Boolean = true,
        /** Неровности печати: перекос полосы и сдвиг базовых линий. */
        val readerImperfect: Boolean = true,
        /** Абзацы отступом первой строки, как в книге, а не отбивкой между ними. */
        val readerIndent: Boolean = true,
        /**
         * На чём читают: телефон, цветная мощная читалка или простая
         * электронная книга. У читалок нет анимаций (каждый кадр - мерцание
         * экрана) и чистая печать: белый лист, чёрные буквы, ни зерна, ни
         * теней; у простой ещё и кегль крупнее. Выставляется разовым набором
         * (setReaderDevice), а подменяется только неизбежное - [readerView].
         */
        val readerDevice: String = DEVICE_PHONE,
        /** Листать кнопками громкости, когда ничего не звучит. */
        val readerVolumeKeys: Boolean = false,
        /**
         * Во весь экран: часы и кнопки системы спрятаны, пока читаешь, - их
         * место отдано тексту (16.11.2026, владелец: «красивые виды сужают
         * полезное пространство»). Время тогда стоит внизу страницы. Полосы
         * системы выдвигаются смахиванием от края и уходят сами.
         */
        val readerFullscreen: Boolean = true,
        /** Яркость экрана в читалке: меньше нуля - как в системе, иначе 0..1. */
        val readerBrightness: Float = -1f,
        /** Насыщенность букв: обычные, плотнее, жирные - тонкий штрих на e-ink и мелком кегле выцветает. */
        val readerWeight: String = WEIGHT_NORMAL,
        /**
         * Что делает тап: правая половина - вперёд, левая - назад, полоса у
         * верха - панели (с 08.12.2026 так с завода); или края листают,
         * середина - панели; или весь экран вперёд, левый край - назад.
         */
        val readerTaps: String = TAPS_EDGES,
        /**
         * Смахивание листает. null - как у устройства: на электронной бумаге
         * да (лист там встаёт сразу), на телефоне нет (08.12.2026, владелец:
         * «когда я пытаюсь снизу потащить, чтобы переключиться на другое
         * приложение, начинает листаться страница»). Без смахивания лист
         * меняется тапом и кнопками - и сразу, без анимации; с 13.12.2026 на
         * телефоне ещё и смахиванием из средней полосы по высоте - тоже
         * сразу (`swipeBand`). true на телефоне - лист едет за пальцем.
         */
        val readerSwipe: Boolean? = null,
        /** Поворот экрана в читалке: как телефон, только книжно или только альбомно. */
        val readerOrientation: String = ORIENT_AUTO,
        /**
         * Промывка электронной бумаги: через сколько страниц экран один раз
         * вспыхивает чёрным и белым. Частичное обновление e-ink оставляет
         * тень прежних страниц, и к десятой странице лист серый - так
         * делают все читалки (23.11.2026). Ноль - не промывать.
         */
        val readerEinkRefresh: Int = EINK_REFRESH_DEFAULT,
        /** Что делает штрих пера по тексту: маркер, выделение или ничего. */
        val readerPen: String = PEN_MARK,
        // Масштаб всего интерфейса: на большом планшете или читалке с крупным
        // экраном система нередко считает плотность малой, и кнопки с надписями
        // выходят мелкими. Множитель к плотности - растёт всё разом, включая
        // текст читалки (кегль там свой, подберётся под устройство).
        val uiScale: Float = 1.0f,
        // Обновление приложения.
        val updateUrl: String = DEFAULT_UPDATE_URL,
        val updateAuto: Boolean = true,
        /** Сверять переход «звук → текст» распознаванием последних секунд. */
        val refineOnSwitch: Boolean = true,
        // Модели: кто отвечает на вопрос по книге и кто пересказывает, и с
        // каким усилием (пусто — «по умолчанию», см. [defaultEffort]).
        // Заводская везде — Опус 5.5: владелец так решил.
        val askModel: String = MODEL_OPUS,
        val askEffort: String = "",
        // Сколько книги показывать модели (имя AskEngine.Scope) и держать ли
        // контекст в кэше час, чтобы разговор из десяти вопросов не оплачивал
        // книгу десять раз. Оба выбираются в самом окне вопроса и помнятся.
        val askScope: String = "",
        val askCache: Boolean = true,
        val recapModel: String = MODEL_OPUS,
        val recapEffort: String = "",
        // Справочник по книге считается пакетным запросом (Batch API, вдвое
        // дешевле): заводская — Опус, книга целиком ему по силам.
        val guideModel: String = MODEL_OPUS,
        // Каталог Флибусты: адрес сайта. Меняется на зеркало, когда основной
        // не открывается, - поэтому настройка, а не константа.
        val flibustaUrl: String = DEFAULT_FLIBUSTA_URL,
        // Озвучка книги без записи системным синтезом: темп и голос. Голос -
        // имя из движка (у Google это «ru-ru-x-…»), пусто - какой движок даст.
        val ttsRate: Float = 1.0f,
        val ttsVoice: String = "",
        // Голос сервера (28.11.2026): читает голос с полки озвучки на домашней
        // видеокарте, потоком. Голос - id с полки сервера, пусто - его заводской
        // (Авраам); адрес двери - пусто: из адреса облака книг (books. → knigi.).
        val ttsServer: Boolean = true,
        val ttsServerVoice: String = "",
        // Интонация голоса сервера (28.11.2026): у чтеца на полке два образца -
        // обычный и «живее» (тот же голос, рассказ с живым движением тона).
        // Саша: «Базовый будет Авраам живее» - поэтому по умолчанию живее.
        val ttsServerLively: Boolean = true,
        val ttsServerUrl: String = "",
        // Советник в каталоге: кто отвечает, с каким усилием, ходить ли в интернет.
        val adviseModel: String = MODEL_OPUS,
        val adviseEffort: String = "",
        val adviseWeb: Boolean = true,
        // Облако по WebDAV: Яндекс.Диск (пароль приложения), Nextcloud, Box.
        // Через него ездят позиции, вопросы и пометки и хранятся книги - без
        // сторонней программы синхронизации папки.
        val cloudUrl: String = DEFAULT_CLOUD_URL,
        val cloudUser: String = "",
        val cloudPass: String = "",
        val cloudDir: String = DEFAULT_CLOUD_DIR,
        val cloudSync: Boolean = true,
        /**
         * Звук с сервера в мобильной сети: потоком, спрашивать или только по
         * Wi-Fi. Заводское - спрашивать: час mp3 на 128 кбит/с - это около
         * 60 МБ, и решать это должен человек, а не приложение.
         */
        val streamMobile: String = MOBILE_ASK,
        /** Сколько записи с сервера держать на телефоне, мегабайт. */
        val streamCacheMb: Int = 2048,
        /** Полка плитками с крупными обложками или списком с маленькими. */
        val shelfLayout: String = LAYOUT_GRID,
        /** Порядок книг на полке: добавленные, открытые, по названию, по автору. */
        val shelfSort: String = SORT_ADDED,
        /** Группы на полке: без групп, серии, авторы - в том же порядке. */
        val shelfGroup: String = GROUP_SERIES,
        /**
         * Своя полка устройства (29.11.2026, П7 ревизии): категории и теги
         * сервера через «|» («Детская|Подростковая|дети 8–12»), имя чипа и
         * включена ли. Это фильтр, а не замок: «Вся библиотека» - одним
         * касанием рядом. Задаётся набором устройства ([Preset]).
         */
        val shelfOnly: String = "",
        val shelfOnlyName: String = "",
        val shelfOnlyOn: Boolean = true,
        /** Полка деревянными полками (29.11.2026): ряды стоят на досках, фон - тёмное дерево. */
        val shelfWood: Boolean = false,
        /** Корешками на полках (29.11.2026): толщина по страницам, цвет обложки. */
        val shelfSpines: Boolean = false,
        /** Закладки на книгах полки - торчат сверху у начатых; выключаются в «⋮». */
        val shelfMarks: Boolean = true,
        /** Люстра над деревянными полками (30.11.2026); выключается в «⋮». */
        val shelfLamp: Boolean = true,
        /**
         * Имя этого устройства в синхронизации мест: у каждого устройства свой
         * файл мест. Пусто - модель телефона.
         */
        val deviceName: String = "",
        /**
         * Родительский код (29.11.2026): «pbkdf2:<итераций>:<соль hex>:<хеш hex>» -
         * как PIN настроек в Genius, сам код не хранится. Пусто - Claude без кода.
         * Задаётся набором устройства ([Preset]), снимается только им же ([ParentGate]).
         */
        val parentPin: String = "",
    ) {
        /** Как устройство подписывает свои места: имя из настроек или модель. */
        val device: String
            get() = deviceName.ifBlank { android.os.Build.MODEL.orEmpty().ifBlank { "устройство" } }

        /** Облако настроено: есть куда и с чем ходить. */
        val cloudReady: Boolean
            get() = cloudUrl.isNotBlank() && cloudUser.isNotBlank() && cloudPass.isNotBlank()

        /**
         * Облако смотрит в корень сервера. Так устроена домашняя библиотека:
         * `Книги/`, `_Слушалка/` и `index.json` лежат прямо от корня.
         */
        val cloudAtRoot: Boolean get() = cloudDir.trim('/').isEmpty()

        /** Путь в облаке для людей: «/_Слушалка» у корня, «Слушалка/_Слушалка» у папки. */
        fun cloudPath(sub: String): String = if (cloudAtRoot) "/$sub" else "$cloudDir/$sub"

        /** Электронная бумага любая: без анимаций, шрифт плотнее, листать кнопками. */
        val readerEink: Boolean get() = readerDevice != DEVICE_PHONE

        /** Смахивание листает: выбрано рукой или, пока не выбрано, - на электронной бумаге. */
        val readerSwipeOn: Boolean get() = readerSwipe ?: readerEink

        /** Простая читалка: плоская страница чёрным по белому, всё приложение тоже. */
        val readerEinkLow: Boolean get() = readerDevice == DEVICE_EINK_LOW

        /** Все папки библиотеки, главная первой. */
        val libraryUris: List<String>
            get() = (listOf(libraryUri) + libraryExtra).filter { it.isNotBlank() }.distinct()
    }

    val flow: StateFlow<Prefs> = context.dataStore.data
        .map { p ->
            Prefs(
                loaded = true,
                apiKey = p[KEY_API] ?: "",
                libraryUri = p[KEY_LIB] ?: "",
                libraryExtra = p[KEY_LIB_EXTRA]?.split('\n')?.filter { it.isNotBlank() } ?: emptyList(),
                profile = p[KEY_PROFILE] ?: "",
                skipSec = p[KEY_SKIP] ?: 10,
                speed = p[KEY_SPEED] ?: 1.0f,
                speakAnswers = p[KEY_SPEAK] ?: false,
                pauseWhileAsking = p[KEY_PAUSE_ASK] ?: true,
                spoilerMarginSec = p[KEY_MARGIN] ?: 120,
                autoRewind = p[KEY_REWIND] ?: true,
                syncPositions = p[KEY_SYNC] ?: true,
                recapAfterHours = p[KEY_RECAP_H] ?: 8,
                skipSilence = p[KEY_SKIP_SILENCE] ?: false,
                readerFont = p[KEY_R_FONT] ?: FONT_BOOK,
                readerSize = p[KEY_R_SIZE] ?: 19,
                readerLineHeight = p[KEY_R_LINE] ?: 1.5f,
                readerMargin = p[KEY_R_MARGIN] ?: 20,
                readerJustify = p[KEY_R_JUSTIFY] ?: true,
                readerTheme = p[KEY_R_THEME] ?: THEME_AUTO,
                readerKeepAwake = p[KEY_R_AWAKE] ?: true,
                readerPaged = p[KEY_R_PAGED] ?: false,
                readerPageStyle = p[KEY_R_PAGE_STYLE]?.takeIf { it in PAGE_STYLES } ?: PAGE_VOLUME,
                readerPageTurn = p[KEY_R_PAGE_TURN]?.takeIf { it in PAGE_TURNS } ?: TURN_DECK,
                readerSpread = p[KEY_R_SPREAD]?.takeIf { it in SPREADS } ?: SPREAD_AUTO,
                readerCardMargin = p[KEY_R_CARD_MARGIN] ?: 10,
                readerShadow = p[KEY_R_SHADOW]?.takeIf { it in SHADOWS } ?: SHADOW_SOFT,
                readerBevel = p[KEY_R_BEVEL] ?: true,
                readerSheen = p[KEY_R_SHEEN] ?: true,
                readerGrain = p[KEY_R_GRAIN] ?: true,
                readerTable = p[KEY_R_TABLE]?.takeIf { it in TABLES } ?: TABLE_MID,
                readerBleed = p[KEY_R_BLEED] ?: true,
                readerBleedLevel = p[KEY_R_BLEED_LEVEL]?.takeIf { it in BLEED_LEVELS } ?: BLEED_MID,
                readerBookTurn = p[KEY_R_BOOK_TURN]?.takeIf { it in BOOK_TURNS } ?: BOOK_TURN_CURL,
                readerBookTilt = p[KEY_R_BOOK_TILT] ?: true,
                readerBookRibbon = p[KEY_R_BOOK_RIBBON] ?: true,
                readerFooter = p[KEY_R_FOOTER]?.takeIf { it in FOOTERS } ?: FOOTER_BOOK,
                readerHyphens = p[KEY_R_HYPHENS] ?: true,
                readerCanon = p[KEY_R_CANON] ?: true,
                readerSmallCaps = p[KEY_R_SMALLCAPS] ?: true,
                readerTypograph = p[KEY_R_TYPOGRAPH] ?: true,
                readerImperfect = p[KEY_R_IMPERFECT] ?: true,
                readerIndent = p[KEY_R_INDENT] ?: true,
                // На электронной книге режим включён сразу: зерно и тени там
                // серая грязь, а анимация - мерцание экрана. Старый тумблер
                // e-ink переезжает в «простую читалку».
                readerDevice = p[KEY_R_DEVICE]?.takeIf { it in DEVICES }
                    ?: if (p[KEY_R_EINK] ?: EinkDevice.likely) DEVICE_EINK_LOW else DEVICE_PHONE,
                readerVolumeKeys = p[KEY_R_VOLKEYS] ?: EinkDevice.likely,
                readerFullscreen = p[KEY_R_FULLSCREEN] ?: true,
                readerBrightness = p[KEY_R_BRIGHTNESS] ?: -1f,
                readerWeight = p[KEY_R_WEIGHT]?.takeIf { it in WEIGHTS } ?: WEIGHT_NORMAL,
                // Свой ключ с 13.12.2026: «Половины» прежнего ключа - чаще всего
                // прежний завод, а не выбор, и уходят на «Края»; «Вперёд везде»
                // выбирают руками - он остаётся.
                readerTaps = p[KEY_R_TAPS2]?.takeIf { it in TAPS }
                    ?: p[KEY_R_TAPS]?.takeIf { it == TAPS_FORWARD }
                    ?: TAPS_EDGES,
                readerSwipe = p[KEY_R_SWIPE],
                readerOrientation = p[KEY_R_ORIENT]?.takeIf { it in ORIENTS } ?: ORIENT_AUTO,
                readerEinkRefresh = p[KEY_R_REFRESH]?.takeIf { it in EINK_REFRESHES } ?: EINK_REFRESH_DEFAULT,
                readerPen = p[KEY_R_PEN]?.takeIf { it in PENS } ?: PEN_MARK,
                uiScale = p[KEY_UI_SCALE]?.takeIf { it in UI_SCALES } ?: 1.0f,
                updateUrl = p[KEY_UPD_URL] ?: DEFAULT_UPDATE_URL,
                updateAuto = p[KEY_UPD_AUTO] ?: true,
                refineOnSwitch = p[KEY_REFINE] ?: true,
                // Модель не из каталога (снятая с API, опечатка старой сборки)
                // откатывается к заводской, а не уезжает в запрос за 404.
                askModel = p[KEY_ASK_MODEL]?.takeIf { it in MODELS } ?: MODEL_OPUS,
                askEffort = p[KEY_ASK_EFFORT]?.takeIf { it in EFFORTS } ?: "",
                // Старый тумблер «вся книга до этого места» переезжает в объём:
                // кто его включал, получает тот же объём и в новом окне.
                askScope = p[KEY_ASK_SCOPE] ?: if (p[KEY_WHOLE] == true) "WHOLE" else "",
                askCache = p[KEY_ASK_CACHE] ?: true,
                recapModel = p[KEY_RECAP_MODEL]?.takeIf { it in MODELS } ?: MODEL_OPUS,
                recapEffort = p[KEY_RECAP_EFFORT]?.takeIf { it in EFFORTS } ?: "",
                guideModel = p[KEY_GUIDE_MODEL]?.takeIf { it in MODELS } ?: MODEL_OPUS,
                flibustaUrl = p[KEY_FLIBUSTA]?.takeIf { it.isNotBlank() && !isOldFlibusta(it) }
                    ?: DEFAULT_FLIBUSTA_URL,
                ttsRate = p[KEY_TTS_RATE] ?: 1.0f,
                ttsVoice = p[KEY_TTS_VOICE] ?: "",
                ttsServer = p[KEY_TTS_SERVER] ?: true,
                ttsServerVoice = p[KEY_TTS_SERVER_VOICE] ?: "",
                ttsServerLively = p[KEY_TTS_SERVER_LIVELY] ?: true,
                ttsServerUrl = p[KEY_TTS_SERVER_URL] ?: "",
                adviseModel = p[KEY_ADVISE_MODEL]?.takeIf { it in MODELS } ?: MODEL_OPUS,
                adviseEffort = p[KEY_ADVISE_EFFORT]?.takeIf { it in EFFORTS } ?: "",
                adviseWeb = p[KEY_ADVISE_WEB] ?: true,
                cloudUrl = p[KEY_CLOUD_URL]?.takeIf { it.isNotBlank() } ?: DEFAULT_CLOUD_URL,
                cloudUser = p[KEY_CLOUD_USER] ?: "",
                cloudPass = p[KEY_CLOUD_PASS] ?: "",
                cloudDir = p[KEY_CLOUD_DIR]?.takeIf { it.isNotBlank() } ?: DEFAULT_CLOUD_DIR,
                cloudSync = p[KEY_CLOUD_SYNC] ?: true,
                streamMobile = p[KEY_STREAM_MOBILE]?.takeIf { it in MOBILES } ?: MOBILE_ASK,
                streamCacheMb = p[KEY_STREAM_CACHE]?.takeIf { it in CACHE_SIZES_MB } ?: 2048,
                shelfLayout = p[KEY_SHELF_LAYOUT]?.takeIf { it in LAYOUTS } ?: LAYOUT_GRID,
                shelfSort = p[KEY_SHELF_SORT]?.takeIf { it in SORTS } ?: SORT_ADDED,
                shelfGroup = p[KEY_SHELF_GROUP]?.takeIf { it in GROUPS } ?: GROUP_SERIES,
                shelfOnly = p[KEY_SHELF_ONLY].orEmpty(),
                shelfOnlyName = p[KEY_SHELF_ONLY_NAME].orEmpty(),
                shelfOnlyOn = p[KEY_SHELF_ONLY_ON] ?: true,
                shelfWood = p[KEY_SHELF_WOOD] ?: false,
                shelfSpines = p[KEY_SHELF_SPINES] ?: false,
                shelfMarks = p[KEY_SHELF_MARKS] ?: true,
                shelfLamp = p[KEY_SHELF_LAMP] ?: true,
                deviceName = p[KEY_DEVICE_NAME] ?: "",
                parentPin = p[KEY_PARENT_PIN] ?: "",
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, Prefs())

    fun now(): Prefs = flow.value

    suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    suspend fun setApiKey(v: String) = edit { it[KEY_API] = v.trim() }
    suspend fun setLibraryUri(v: String) = edit { it[KEY_LIB] = v }
    suspend fun addLibraryExtra(v: String) = edit {
        val list = (it[KEY_LIB_EXTRA]?.split('\n') ?: emptyList()).filter { s -> s.isNotBlank() }
        if (v !in list && v != it[KEY_LIB]) it[KEY_LIB_EXTRA] = (list + v).joinToString("\n")
    }
    suspend fun removeLibraryExtra(v: String) = edit {
        val list = (it[KEY_LIB_EXTRA]?.split('\n') ?: emptyList()).filter { s -> s.isNotBlank() && s != v }
        it[KEY_LIB_EXTRA] = list.joinToString("\n")
    }
    suspend fun setProfile(v: String) = edit { it[KEY_PROFILE] = v.trim() }
    suspend fun setSkipSec(v: Int) = edit { it[KEY_SKIP] = v.coerceIn(5, 60) }
    suspend fun setSpeed(v: Float) = edit { it[KEY_SPEED] = v.coerceIn(0.5f, 3.0f) }
    suspend fun setSpeakAnswers(v: Boolean) = edit { it[KEY_SPEAK] = v }
    suspend fun setPauseWhileAsking(v: Boolean) = edit { it[KEY_PAUSE_ASK] = v }
    suspend fun setSpoilerMargin(v: Int) = edit { it[KEY_MARGIN] = v.coerceIn(0, 1800) }
    suspend fun setAutoRewind(v: Boolean) = edit { it[KEY_REWIND] = v }
    suspend fun setSyncPositions(v: Boolean) = edit { it[KEY_SYNC] = v }
    suspend fun setRecapAfterHours(v: Int) = edit { it[KEY_RECAP_H] = v.coerceIn(1, 240) }
    suspend fun setSkipSilence(v: Boolean) = edit { it[KEY_SKIP_SILENCE] = v }
    suspend fun setReaderFont(v: String) = edit { it[KEY_R_FONT] = v }
    suspend fun setReaderSize(v: Int) = edit { it[KEY_R_SIZE] = v.coerceIn(12, 34) }
    suspend fun setReaderLineHeight(v: Float) = edit { it[KEY_R_LINE] = v.coerceIn(1.0f, 2.4f) }
    suspend fun setReaderMargin(v: Int) = edit { it[KEY_R_MARGIN] = v.coerceIn(0, 64) }
    suspend fun setReaderJustify(v: Boolean) = edit { it[KEY_R_JUSTIFY] = v }
    suspend fun setReaderTheme(v: String) = edit { it[KEY_R_THEME] = v }
    suspend fun setReaderKeepAwake(v: Boolean) = edit { it[KEY_R_AWAKE] = v }
    suspend fun setReaderPaged(v: Boolean) = edit { it[KEY_R_PAGED] = v }
    suspend fun setReaderPageStyle(v: String) = edit { if (v in PAGE_STYLES) it[KEY_R_PAGE_STYLE] = v }
    suspend fun setReaderPageTurn(v: String) = edit { if (v in PAGE_TURNS) it[KEY_R_PAGE_TURN] = v }
    suspend fun setReaderSpread(v: String) = edit { if (v in SPREADS) it[KEY_R_SPREAD] = v }
    suspend fun setReaderCardMargin(v: Int) = edit { it[KEY_R_CARD_MARGIN] = v.coerceIn(0, 28) }
    suspend fun setReaderShadow(v: String) = edit { if (v in SHADOWS) it[KEY_R_SHADOW] = v }
    suspend fun setReaderBevel(v: Boolean) = edit { it[KEY_R_BEVEL] = v }
    suspend fun setReaderSheen(v: Boolean) = edit { it[KEY_R_SHEEN] = v }
    suspend fun setReaderGrain(v: Boolean) = edit { it[KEY_R_GRAIN] = v }
    suspend fun setReaderTable(v: Float) = edit { if (v in TABLES) it[KEY_R_TABLE] = v }
    suspend fun setReaderBleed(v: Boolean) = edit { it[KEY_R_BLEED] = v }
    suspend fun setReaderBleedLevel(v: Float) = edit { if (v in BLEED_LEVELS) it[KEY_R_BLEED_LEVEL] = v }
    suspend fun setReaderBookTurn(v: String) = edit { if (v in BOOK_TURNS) it[KEY_R_BOOK_TURN] = v }
    suspend fun setReaderBookTilt(v: Boolean) = edit { it[KEY_R_BOOK_TILT] = v }
    suspend fun setReaderBookRibbon(v: Boolean) = edit { it[KEY_R_BOOK_RIBBON] = v }
    suspend fun setReaderFooter(v: String) = edit { if (v in FOOTERS) it[KEY_R_FOOTER] = v }
    suspend fun setReaderHyphens(v: Boolean) = edit { it[KEY_R_HYPHENS] = v }
    suspend fun setReaderCanon(v: Boolean) = edit { it[KEY_R_CANON] = v }
    suspend fun setReaderSmallCaps(v: Boolean) = edit { it[KEY_R_SMALLCAPS] = v }
    suspend fun setReaderTypograph(v: Boolean) = edit { it[KEY_R_TYPOGRAPH] = v }
    suspend fun setReaderImperfect(v: Boolean) = edit { it[KEY_R_IMPERFECT] = v }

    /**
     * Книжный набор одним нажатием: гарнитура, интерлиньяж, поля и все
     * тонкости разом. Настройки эти живут порознь нарочно - владелец хочет
     * сравнивать, - но выставлять их по одной ради «как в книге» утомительно.
     */
    suspend fun setBookTypography() = edit {
        it[KEY_R_FONT] = FONT_BOOK
        it[KEY_R_LINE] = 1.32f
        it[KEY_R_MARGIN] = 20
        it[KEY_R_HYPHENS] = true
        it[KEY_R_INDENT] = true
        it[KEY_R_CANON] = true
        it[KEY_R_SMALLCAPS] = true
        it[KEY_R_TYPOGRAPH] = true
        it[KEY_R_IMPERFECT] = true
        it[KEY_R_FOOTER] = FOOTER_BOOK
        it[KEY_R_PAGE_STYLE] = PAGE_VOLUME
    }
    suspend fun setReaderIndent(v: Boolean) = edit { it[KEY_R_INDENT] = v }
    suspend fun setReaderFullscreen(v: Boolean) = edit { it[KEY_R_FULLSCREEN] = v }
    suspend fun setReaderBrightness(v: Float) = edit { it[KEY_R_BRIGHTNESS] = if (v < 0f) -1f else v.coerceIn(0.01f, 1f) }
    suspend fun setReaderWeight(v: String) = edit { if (v in WEIGHTS) it[KEY_R_WEIGHT] = v }
    suspend fun setReaderTaps(v: String) = edit { if (v in TAPS) it[KEY_R_TAPS2] = v }
    suspend fun setReaderSwipe(v: Boolean) = edit { it[KEY_R_SWIPE] = v }
    suspend fun setReaderOrientation(v: String) = edit { if (v in ORIENTS) it[KEY_R_ORIENT] = v }
    suspend fun setReaderEinkRefresh(v: Int) = edit { if (v in EINK_REFRESHES) it[KEY_R_REFRESH] = v }
    suspend fun setReaderPen(v: String) = edit { if (v in PENS) it[KEY_R_PEN] = v }

    /**
     * Устройство - разовый набор, а не вечная подмена (16.11.2026). Раньше
     * режим читалки подменял выбранное на время чтения: на Boox выбирали
     * «Книжный» - и видели плоско, менять вид приходилось «в трёх местах».
     * Теперь выбор устройства один раз выставляет то, что электронной бумаге
     * идёт, и дальше что выбрано - то и на экране. Остаётся только то, без
     * чего e-ink мерцает: страницами и без анимаций ([readerView]).
     */
    suspend fun setReaderDevice(v: String) = edit {
        if (v !in DEVICES) return@edit
        val was = it[KEY_R_DEVICE] ?: if (it[KEY_R_EINK] ?: EinkDevice.likely) DEVICE_EINK_LOW else DEVICE_PHONE
        if (was == v) return@edit
        it[KEY_R_DEVICE] = v
        applyDevicePreset(it, was, v)
        it[KEY_DEVICE_PRESET] = DEVICE_PRESET_VERSION
    }

    /**
     * Один раз после обновления: у читалки, жившей подменой, то, что она
     * показывала, становится сохранённым - после обновления на экране ничего
     * не меняется, а дальше вид правится в одном месте.
     */
    suspend fun migrateDevicePreset() = edit {
        val version = it[KEY_DEVICE_PRESET] ?: 0
        if (version >= DEVICE_PRESET_VERSION) return@edit
        val device = it[KEY_R_DEVICE]?.takeIf { d -> d in DEVICES }
            ?: if (it[KEY_R_EINK] ?: EinkDevice.likely) DEVICE_EINK_LOW else DEVICE_PHONE
        if (version < 1) applyDevicePreset(it, DEVICE_PHONE, device)
        // Второй набор (23.11.2026) - только чистая печать: кегль и прочее,
        // что выставил первый, не трогаем, иначе он вырос бы ещё раз.
        else if (device != DEVICE_PHONE) applyCleanInk(it)
        it[KEY_DEVICE_PRESET] = DEVICE_PRESET_VERSION
    }

    /**
     * Чистая печать для электронной бумаги (23.11.2026). Владелец на Boox:
     * «нечёткие буквы, небелая страница, и буквы нечёрные». Кремовая бумага
     * и тёплая тёмно-серая краска на e-ink - не цвет, а растр: цветная
     * Kaleido рисует их точками сквозь цветной фильтр вдвое реже чёрного, и
     * буква рассыпается. Зерно, просвет оборота и тени - та же серая сыпь.
     * Поэтому на любой читалке один раз: чистый белый и чистый чёрный,
     * плоский лист без рисунка бумаги. Дальше что выбрано - то и на экране.
     */
    private fun applyCleanInk(p: androidx.datastore.preferences.core.MutablePreferences) {
        p[KEY_R_PAGED] = true
        p[KEY_R_PAGE_STYLE] = PAGE_FLAT
        p[KEY_R_SHADOW] = SHADOW_NONE
        p[KEY_R_BEVEL] = false
        p[KEY_R_SHEEN] = false
        p[KEY_R_GRAIN] = false
        p[KEY_R_IMPERFECT] = false
        p[KEY_R_BLEED] = false
        p[KEY_R_BOOK_TURN] = BOOK_TURN_FADE
        val dark = p[KEY_R_THEME] in setOf(THEME_BLACK, THEME_GREY, THEME_WARM, THEME_EINK_NIGHT)
        p[KEY_R_THEME] = if (dark) THEME_EINK_NIGHT else THEME_EINK
        if (p[KEY_R_WEIGHT] == null || p[KEY_R_WEIGHT] == WEIGHT_NORMAL) p[KEY_R_WEIGHT] = WEIGHT_MEDIUM
    }

    /**
     * Готовый набор вида (29.11.2026, Ч2): «Книга», «Бумага», «Ночь», «Тёплая
     * ночь», «Boox» - карточками сверху листа «Вид», как темы в Apple Books и
     * Kindle. В листе около 45 настроек, а меняют обычно одно: день или ночь.
     * Набор ставит основу; дальше любую мелочь можно подправить, как раньше.
     */
    suspend fun applyLook(look: String) = edit { p ->
        val d = Prefs()
        fun volume() {
            p[KEY_R_SHADOW] = d.readerShadow
            p[KEY_R_BEVEL] = d.readerBevel
            p[KEY_R_SHEEN] = d.readerSheen
            p[KEY_R_GRAIN] = d.readerGrain
            p[KEY_R_IMPERFECT] = d.readerImperfect
            p[KEY_R_BLEED] = d.readerBleed
            p[KEY_R_BOOK_TURN] = d.readerBookTurn
        }
        when (look) {
            LOOK_BOOK -> {
                p[KEY_R_PAGE_STYLE] = PAGE_VOLUME
                p[KEY_R_THEME] = THEME_AUTO
                p[KEY_R_PAGED] = true
                volume()
            }
            LOOK_PAPER -> {
                p[KEY_R_PAGE_STYLE] = PAGE_PAPER
                p[KEY_R_THEME] = THEME_PAPER
                p[KEY_R_PAGED] = true
                volume()
            }
            LOOK_NIGHT -> {
                p[KEY_R_THEME] = THEME_BLACK
                // Ночью без блика и зерна: на чёрной бумаге они светятся.
                p[KEY_R_SHEEN] = false
                p[KEY_R_GRAIN] = false
            }
            LOOK_WARM -> {
                p[KEY_R_THEME] = THEME_WARM
                p[KEY_R_SHEEN] = false
                p[KEY_R_GRAIN] = false
            }
            LOOK_EINK -> applyCleanInk(p)
        }
    }

    private fun applyDevicePreset(p: androidx.datastore.preferences.core.MutablePreferences, from: String, to: String) {
        val size = p[KEY_R_SIZE] ?: 19
        when (to) {
            DEVICE_EINK_LOW -> {
                applyCleanInk(p)
                if (from != DEVICE_EINK_LOW) p[KEY_R_SIZE] = (size + EINK_SIZE_BOOST).coerceIn(12, 34)
            }
            DEVICE_EINK_HIGH -> {
                // Цветной читалке - та же чистая печать: цвет у неё в
                // картинках и обложках, а текст держится только чёрным по белому.
                applyCleanInk(p)
                if (from == DEVICE_EINK_LOW) p[KEY_R_SIZE] = (size - EINK_SIZE_BOOST).coerceIn(12, 34)
            }
            else -> if (from != DEVICE_PHONE) {
                p[KEY_R_WEIGHT] = WEIGHT_NORMAL
                if (from == DEVICE_EINK_LOW) p[KEY_R_SIZE] = (size - EINK_SIZE_BOOST).coerceIn(12, 34)
                // Чистая бумага - у обеих читалок (23.11.2026): телефону - обратно своя.
                if (p[KEY_R_THEME] == THEME_EINK) p[KEY_R_THEME] = THEME_AUTO
                if (p[KEY_R_THEME] == THEME_EINK_NIGHT) p[KEY_R_THEME] = THEME_BLACK
            }
        }
    }
    suspend fun setReaderVolumeKeys(v: Boolean) = edit { it[KEY_R_VOLKEYS] = v }
    suspend fun setUiScale(v: Float) = edit { if (v in UI_SCALES) it[KEY_UI_SCALE] = v }
    suspend fun setUpdateUrl(v: String) = edit { it[KEY_UPD_URL] = v.trim() }
    suspend fun setUpdateAuto(v: Boolean) = edit { it[KEY_UPD_AUTO] = v }
    suspend fun setRefineOnSwitch(v: Boolean) = edit { it[KEY_REFINE] = v }
    suspend fun setAskModel(v: String) = edit { if (v in MODELS) it[KEY_ASK_MODEL] = v }
    suspend fun setAskEffort(v: String) = edit { if (v in EFFORTS) it[KEY_ASK_EFFORT] = v }
    suspend fun setAskScope(v: String) = edit { it[KEY_ASK_SCOPE] = v }
    suspend fun setAskCache(v: Boolean) = edit { it[KEY_ASK_CACHE] = v }
    suspend fun setGuideModel(v: String) = edit { if (v in MODELS) it[KEY_GUIDE_MODEL] = v }
    suspend fun setRecapModel(v: String) = edit { if (v in MODELS) it[KEY_RECAP_MODEL] = v }
    suspend fun setRecapEffort(v: String) = edit { if (v in EFFORTS) it[KEY_RECAP_EFFORT] = v }
    suspend fun setFlibustaUrl(v: String) = edit { it[KEY_FLIBUSTA] = v.trim() }
    suspend fun setTtsRate(v: Float) = edit { it[KEY_TTS_RATE] = v.coerceIn(0.5f, 2.5f) }
    suspend fun setTtsVoice(v: String) = edit { it[KEY_TTS_VOICE] = v }
    suspend fun setTtsServer(v: Boolean) = edit { it[KEY_TTS_SERVER] = v }
    suspend fun setTtsServerVoice(v: String) = edit { it[KEY_TTS_SERVER_VOICE] = v }
    suspend fun setTtsServerLively(v: Boolean) = edit { it[KEY_TTS_SERVER_LIVELY] = v }
    suspend fun setTtsServerUrl(v: String) = edit { it[KEY_TTS_SERVER_URL] = v.trim() }
    suspend fun setAdviseModel(v: String) = edit { if (v in MODELS) it[KEY_ADVISE_MODEL] = v }
    suspend fun setAdviseEffort(v: String) = edit { if (v in EFFORTS) it[KEY_ADVISE_EFFORT] = v }
    suspend fun setAdviseWeb(v: Boolean) = edit { it[KEY_ADVISE_WEB] = v }
    suspend fun setCloudUrl(v: String) = edit { it[KEY_CLOUD_URL] = v.trim().trimEnd('/') }
    suspend fun setCloudUser(v: String) = edit { it[KEY_CLOUD_USER] = v.trim() }
    suspend fun setCloudPass(v: String) = edit { it[KEY_CLOUD_PASS] = v.trim() }
    suspend fun setCloudDir(v: String) = edit {
        val t = v.trim()
        // «/» - корень сервера. Пустая строка значит «не задано» и откатывается
        // к заводской папке, поэтому корень хранится явным слешем.
        it[KEY_CLOUD_DIR] = if (t.isNotEmpty() && t.trim('/').isEmpty()) ROOT_DIR else t.trim('/')
    }
    suspend fun setCloudSync(v: Boolean) = edit { it[KEY_CLOUD_SYNC] = v }
    suspend fun setStreamMobile(v: String) = edit { if (v in MOBILES) it[KEY_STREAM_MOBILE] = v }
    suspend fun setStreamCacheMb(v: Int) = edit { if (v in CACHE_SIZES_MB) it[KEY_STREAM_CACHE] = v }
    suspend fun setShelfLayout(v: String) = edit { if (v in LAYOUTS) it[KEY_SHELF_LAYOUT] = v }
    suspend fun setShelfSort(v: String) = edit { if (v in SORTS) it[KEY_SHELF_SORT] = v }
    suspend fun setShelfGroup(v: String) = edit { if (v in GROUPS) it[KEY_SHELF_GROUP] = v }
    suspend fun setShelfOnlyOn(on: Boolean) = edit { it[KEY_SHELF_ONLY_ON] = on }
    suspend fun setShelfWood(on: Boolean) = edit { it[KEY_SHELF_WOOD] = on }
    suspend fun setShelfSpines(on: Boolean) = edit { it[KEY_SHELF_SPINES] = on }
    suspend fun setShelfMarks(on: Boolean) = edit { it[KEY_SHELF_MARKS] = on }
    suspend fun setShelfLamp(on: Boolean) = edit { it[KEY_SHELF_LAMP] = on }
    suspend fun setDeviceName(v: String) = edit { it[KEY_DEVICE_NAME] = v.trim() }
    suspend fun setParentPin(v: String) = edit { it[KEY_PARENT_PIN] = v.trim() }

    /**
     * Готовый набор устройства ([Preset]): только дописывает пустое. Что уже
     * выбрано на устройстве - имя, облако, ключ - не трогает, поэтому сборка с
     * набором, поставленная поверх чужой Слушалки, её не перепишет.
     */
    suspend fun fillPreset(j: org.json.JSONObject, mark: String) = edit { p ->
        // Один набор - один раз: иначе снятый в настройках родительский код
        // возвращался бы при каждом запуске, пока стоит сборка с набором.
        if (p[KEY_PRESET_MARK] == mark) return@edit
        p[KEY_PRESET_MARK] = mark
        fun put(key: Preferences.Key<String>, v: String) {
            if (v.isNotBlank() && p[key].isNullOrBlank()) p[key] = v
        }
        put(KEY_PROFILE, j.optString("profile").trim())
        put(KEY_DEVICE_NAME, j.optString("device").trim())
        put(KEY_CLOUD_URL, j.optString("cloudUrl").trim().trimEnd('/'))
        put(KEY_CLOUD_USER, j.optString("cloudUser").trim())
        put(KEY_CLOUD_PASS, j.optString("cloudPass").trim())
        val dir = j.optString("cloudDir").trim()
        put(KEY_CLOUD_DIR, if (dir.isNotEmpty() && dir.trim('/').isEmpty()) ROOT_DIR else dir.trim('/'))
        put(KEY_API, j.optString("apiKey").trim())
        j.optString("readerDevice").takeIf { it in DEVICES }?.let { put(KEY_R_DEVICE, it) }
        // Своя полка: {"name": "Детям и подросткам", "only": ["Детская", "Подростковая", "дети 8–12"]}.
        j.optJSONObject("shelf")?.let { o ->
            val only = o.optJSONArray("only")?.let { a -> (0 until a.length()).map { a.optString(it).trim() } }
                .orEmpty().filter { it.isNotBlank() && '|' !in it }
            if (only.isNotEmpty()) {
                put(KEY_SHELF_ONLY, only.joinToString("|"))
                put(KEY_SHELF_ONLY_NAME, o.optString("name").trim().ifBlank { only.joinToString(", ") })
            }
        }
        // Родительский код - солью и хешем, как в Genius: {"iter", "salt", "hash"}.
        j.optJSONObject("parentPin")?.let { o ->
            val iter = o.optInt("iter")
            val salt = o.optString("salt").trim().lowercase()
            val hash = o.optString("hash").trim().lowercase()
            val hex = Regex("^[0-9a-f]+$")
            if (iter > 0 && hex.matches(salt) && hex.matches(hash)) put(KEY_PARENT_PIN, "pbkdf2:$iter:$salt:$hash")
        }
    }

    companion object {
        // Модели - в ask/Models.kt: там же имена, цены и «по умолчанию».
        const val MODEL_OPUS = ru.zf.slushalka.ask.Models.OPUS_ID
        const val MODEL_SONNET = ru.zf.slushalka.ask.Models.SONNET_ID
        const val MODEL_FABLE = ru.zf.slushalka.ask.Models.FABLE_ID

        /** Что можно выбрать в настройках; порядок - от дешёвой к дорогой. */
        val MODELS = ru.zf.slushalka.ask.Models.ALL.map { it.id }

        fun modelLabel(model: String): String = ru.zf.slushalka.ask.Models.of(model)?.label ?: model

        /** output_config.effort; пустая строка — «по умолчанию», см. [defaultEffort]. */
        val EFFORTS = listOf("", "low", "medium", "high", "xhigh", "max")

        fun effortLabel(effort: String): String = if (effort.isBlank()) "по умолчанию" else effort

        /** Что значит «по умолчанию» для этой модели - см. [ru.zf.slushalka.ask.Models.Model.defaultEffort]. */
        fun defaultEffort(model: String): String = ru.zf.slushalka.ask.Models.of(model)?.defaultEffort ?: ""


        /** Знаков в «странице»: стандартная машинописная - 1800. */
        const val PAGE_CHARS = 1800

        /** Ступени масштаба интерфейса; 1,0 - как считает система. */
        val UI_SCALES = listOf(1.0f, 1.15f, 1.3f, 1.5f, 1.75f)

        /**
         * Где приложение ищет свежую сборку. Каждый пуш в ветку `slushalka`
         * уезжает в ветку `apk-builds` вместе со СВОИМ файлом версий - его и
         * читаем. Лежащий рядом `build-info.txt` - файл Правки: до 06.09 обе
         * линии писали его по очереди, и Слушалка предлагала «версию 358» с
         * чужим APK внутри.
         */
        const val DEFAULT_UPDATE_URL =
            "https://raw.githubusercontent.com/atsakunov-prog/Pravka/apk-builds/slushalka-build-info.txt"

        /** Адрес каталога Флибусты. Ленты OPDS лежат под `/opds`. */
        const val DEFAULT_FLIBUSTA_URL = "https://flibusta.site"

        /**
         * Прежний заводской адрес. Поле настроек записывает всё, что в нём
         * побывало, так что `flibusta.is` мог остаться и у тех, кто его не
         * выбирал; 05.10 владелец перевёл каталог на `.site` - переезжают все,
         * у кого записан прежний. Своё зеркало остаётся своим.
         */
        private fun isOldFlibusta(url: String): Boolean =
            url.trim().substringAfter("://").trimEnd('/').removePrefix("www.").equals("flibusta.is", ignoreCase = true)

        /** WebDAV Яндекс.Диска: логин - почта, пароль - «пароль приложения» из id.yandex.ru. */
        const val DEFAULT_CLOUD_URL = "https://webdav.yandex.ru"
        const val DEFAULT_CLOUD_DIR = "Слушалка"
        /** Папка облака «корень сервера»: так подключается домашняя библиотека. */
        const val ROOT_DIR = "/"

        /**
         * Домашняя библиотека: WebDAV на rclone, раскладка от корня, логин и
         * пароль у каждого устройства свои. Подставляется кнопкой в настройках
         * облака - набирать адрес на электронной книге мучительно.
         */
        const val HOME_LIBRARY_URL = "https://books.znakomiy.netcraze.pro:8443"

        // Звук с сервера в мобильной сети.
        const val MOBILE_STREAM = "stream"
        const val MOBILE_ASK = "ask"
        const val MOBILE_WIFI = "wifi"
        val MOBILES = listOf(MOBILE_STREAM, MOBILE_ASK, MOBILE_WIFI)

        fun mobileLabel(v: String): String = when (v) {
            MOBILE_STREAM -> "Потоком"
            MOBILE_ASK -> "Спрашивать"
            else -> "Только Wi-Fi"
        }

        // Полка: плитки с крупными обложками или список.
        const val LAYOUT_GRID = "grid"
        const val LAYOUT_LIST = "list"
        val LAYOUTS = listOf(LAYOUT_GRID, LAYOUT_LIST)

        // Порядок полки. «Добавленные» - заводской (08.10.2026, владелец: «они
        // лежат в каком-то странном порядке, давай по дате добавления»):
        // продолжить и так можно карточкой сверху, а полка - это что пришло.
        const val SORT_ADDED = "added"
        const val SORT_RECENT = "recent"
        const val SORT_TITLE = "title"
        const val SORT_AUTHOR = "author"
        val SORTS = listOf(SORT_ADDED, SORT_RECENT, SORT_TITLE, SORT_AUTHOR)

        fun sortLabel(v: String): String = when (v) {
            SORT_RECENT -> "Открытые недавно"
            SORT_TITLE -> "По названию"
            SORT_AUTHOR -> "По автору"
            else -> "Добавленные"
        }

        // Группы - поверх порядка, а не вместо него: серия встаёт туда, где
        // стоит её самая верхняя книга. Заводские - серии.
        const val GROUP_NONE = "none"
        const val GROUP_SERIES = "series"
        const val GROUP_AUTHOR = "author"
        // Категории сервера (tags.py, 17.10.2026, владелец: «категории книгам присвоим, чтобы можно было сортировать»)
        const val GROUP_CATEGORY = "category"
        val GROUPS = listOf(GROUP_NONE, GROUP_SERIES, GROUP_AUTHOR, GROUP_CATEGORY)

        fun groupLabel(v: String): String = when (v) {
            GROUP_NONE -> "Без групп"
            GROUP_AUTHOR -> "Авторы вместе"
            GROUP_CATEGORY -> "По категориям"
            else -> "Серии вместе"
        }

        /** Ступени кэша записи: от полугига до восьми. */
        val CACHE_SIZES_MB = listOf(512, 1024, 2048, 4096, 8192)

        /**
         * Книжный - Literata, своя гарнитура в ресурсах. Системный «с
         * засечками» на разных прошивках разворачивается в разную гарнитуру
         * (у владельца книжный вид рисовался гротеском), а книга должна
         * выглядеть одинаково везде.
         */
        const val FONT_BOOK = "book"
        const val FONT_SERIF = "serif"
        const val FONT_SANS = "sans"
        const val FONT_MONO = "mono"

        // Свои гарнитуры, все под SIL OFL и с полной кириллицей (с «ё»,
        // ёлочками и «№»), урезанные до латиницы, кириллицы и знаков - чтобы
        // APK не пух. PT Serif и PT Sans - русская классика ПараТайпа, Lora -
        // тёплая каллиграфическая, Merriweather и Bitter - крепкие, их и берут
        // для электронной бумаги: тонкие штрихи там выцветают.
        const val FONT_PT_SERIF = "pt_serif"
        const val FONT_LORA = "lora"
        const val FONT_MERRIWEATHER = "merriweather"
        const val FONT_BITTER = "bitter"
        const val FONT_PT_SANS = "pt_sans"

        /** Что предлагается в «Шрифте», по порядку: сначала книжные. */
        val FONTS = listOf(
            FONT_BOOK to "Literata",
            FONT_PT_SERIF to "PT Serif",
            FONT_LORA to "Lora",
            FONT_MERRIWEATHER to "Merriweather",
            FONT_BITTER to "Bitter",
            FONT_PT_SANS to "PT Sans",
            FONT_SERIF to "Системный",
            FONT_SANS to "Рубленый",
            FONT_MONO to "Машинописный",
        )

        /** На сколько пунктов крупнее кегль на электронной книге: экран там дальше от глаз и зернистее. */
        const val EINK_SIZE_BOOST = 3

        // На чём читают. Владелец: «у меня везде мощные классные читалки, и
        // цветные, там это должно зайти - не анимации, а сама книжка».
        const val DEVICE_PHONE = "phone"
        const val DEVICE_EINK_HIGH = "eink_high"
        const val DEVICE_EINK_LOW = "eink_low"

        val DEVICES = listOf(DEVICE_PHONE, DEVICE_EINK_HIGH, DEVICE_EINK_LOW)

        fun deviceLabel(v: String): String = when (v) {
            DEVICE_PHONE -> "Телефон"
            DEVICE_EINK_HIGH -> "Читалка (цветная)"
            else -> "Читалка (простая)"
        }

        // Тема читалки живёт отдельно от темы приложения: читают и днём на
        // свету, и ночью в постели, и переключать это хочется одним тапом.
        /** Готовые наборы вида (Ч2): [applyLook]. */
        const val LOOK_BOOK = "book"
        const val LOOK_PAPER = "paper"
        const val LOOK_NIGHT = "night"
        const val LOOK_WARM = "warm"
        const val LOOK_EINK = "eink"
        val LOOKS = listOf(LOOK_BOOK to "Книга", LOOK_PAPER to "Бумага", LOOK_NIGHT to "Ночь", LOOK_WARM to "Тёплая ночь", LOOK_EINK to "Boox")

        /** Какой набор сейчас на странице; пусто - свой. */
        fun lookOf(p: Prefs): String = when {
            p.readerTheme == THEME_EINK || p.readerTheme == THEME_EINK_NIGHT -> LOOK_EINK
            p.readerTheme == THEME_BLACK -> LOOK_NIGHT
            p.readerTheme == THEME_WARM -> LOOK_WARM
            p.readerPageStyle == PAGE_PAPER -> LOOK_PAPER
            p.readerPageStyle == PAGE_VOLUME && p.readerTheme == THEME_AUTO -> LOOK_BOOK
            else -> ""
        }

        const val THEME_AUTO = "auto"
        const val THEME_PAPER = "paper"
        const val THEME_SEPIA = "sepia"
        const val THEME_GREY = "grey"
        const val THEME_BLACK = "black"
        /** Тёплая ночная: тёмно-коричневая бумага и песочные буквы - меньше синего в постели. */
        const val THEME_WARM = "warm"
        /** По времени суток: днём бумага, вечером сепия, ночью тёплая. */
        const val THEME_TIME = "time"
        // Только для режима e-ink, в выборе бумаги их нет: чистый белый и
        // чистый чёрный, без тёплого оттенка - на электронной бумаге он серый.
        const val THEME_EINK = "eink"
        const val THEME_EINK_NIGHT = "eink_night"

        // Вид страницы. Заводской - «стопка»: страница как верхняя карточка
        // колоды, ради этого всё и затевалось. Ключи остались прежними, чтобы
        // выбор владельца пережил смену самого вида.
        const val PAGE_BOOK = "book"
        /** Книжный: обложка по краям, корешок, срез блока - как настоящий том. */
        const val PAGE_VOLUME = "volume"
        const val PAGE_SOFT = "soft"
        const val PAGE_FLAT = "flat"
        /**
         * Бумага во весь экран (16.11.2026): лист книжного вида - волокна,
         * облачность, тень сгиба у корешка, свет из окна, - но без переплёта,
         * стола и полей вокруг. Красота живёт в полях самой страницы, ширина
         * строки та же, что у плоского.
         */
        const val PAGE_PAPER = "paper"

        /** По порядку: от простого к нарядному; первые два - во весь экран. */
        val PAGE_STYLES = listOf(PAGE_FLAT, PAGE_PAPER, PAGE_VOLUME, PAGE_BOOK, PAGE_SOFT)

        fun pageStyleLabel(style: String): String = when (style) {
            PAGE_VOLUME -> "Книга"
            PAGE_BOOK -> "Колода"
            PAGE_SOFT -> "Карточка"
            PAGE_PAPER -> "Бумага"
            else -> "Плоско"
        }

        /** Чем вид хорош - одной строкой под выбором. */
        fun pageStyleNote(style: String): String = when (style) {
            PAGE_VOLUME -> "Настоящий том на столе: переплёт под цвет обложки, корешок, обрез, загиб листа. Нарядно, но поля стола отнимают место."
            PAGE_BOOK -> "Страница - верхняя карточка колоды с тенью; под ней кромки следующих, колода тает по мере чтения."
            PAGE_SOFT -> "Одна карточка со светом и тенью на столе, без колоды."
            PAGE_PAPER -> "Лист из книжного вида во весь экран: волокна бумаги, тень сгиба у корешка, свет из окна. Места - как у плоского."
            else -> "Ровная заливка во весь экран - больше всего текста, ничего лишнего."
        }

        // Насыщенность букв: на электронной бумаге и мелким кеглем тонкий
        // штрих выцветает - раньше «плотнее» включалось только режимом e-ink.
        const val WEIGHT_NORMAL = "normal"
        const val WEIGHT_MEDIUM = "medium"
        const val WEIGHT_BOLD = "bold"
        val WEIGHTS = listOf(WEIGHT_NORMAL, WEIGHT_MEDIUM, WEIGHT_BOLD)

        fun weightLabel(v: String): String = when (v) {
            WEIGHT_MEDIUM -> "Плотнее"
            WEIGHT_BOLD -> "Жирно"
            else -> "Обычно"
        }

        // Тап по странице. «Края» (с завода с 13.12.2026, владелец: «края
        // экрана - перелистывание, а середина - показать или убрать эти две
        // плашки»): у «Половин» середины нет, панели открывались полосой у
        // верха, а её закрывала сама верхняя плашка - панели не уходили.
        // «Половины» - правая вперёд, левая назад, панели - полоса у верха.
        // «Вперёд» - для одной руки: весь экран листает вперёд, назад -
        // только левый край, панели - верхний край.
        const val TAPS_HALVES = "halves"
        const val TAPS_EDGES = "edges"
        const val TAPS_FORWARD = "forward"
        val TAPS = listOf(TAPS_EDGES, TAPS_HALVES, TAPS_FORWARD)

        fun tapsLabel(v: String): String = when (v) {
            TAPS_HALVES -> "Половины"
            TAPS_FORWARD -> "Вперёд везде"
            else -> "Края листают"
        }

        // Поворот экрана в читалке: в постели на боку телефон норовит лечь альбомом.
        const val ORIENT_AUTO = "auto"
        const val ORIENT_PORTRAIT = "portrait"
        const val ORIENT_LANDSCAPE = "landscape"
        val ORIENTS = listOf(ORIENT_AUTO, ORIENT_PORTRAIT, ORIENT_LANDSCAPE)

        fun orientLabel(v: String): String = when (v) {
            ORIENT_PORTRAIT -> "Книжно"
            ORIENT_LANDSCAPE -> "Альбомно"
            else -> "Как телефон"
        }

        /** Версия разового набора устройства: выросла - набор применяется ещё раз (см. [migrateDevicePreset]). */
        const val DEVICE_PRESET_VERSION = 2

        // Промывка электронной бумаги: раз в столько страниц экран вспыхивает
        // чёрным и белым и стирает тень прежних страниц. Ноль - не промывать.
        val EINK_REFRESHES = listOf(0, 1, 5, 10, 20)
        const val EINK_REFRESH_DEFAULT = 10

        fun einkRefreshLabel(v: Int): String = when (v) {
            0 -> "Нет"
            1 -> "Каждую"
            else -> "Раз в $v"
        }

        // Перо (23.11.2026, Boox с пером): штрих по строке - маркер сразу или
        // только выделение, с которым дальше как с выделенным пальцем.
        const val PEN_MARK = "mark"
        const val PEN_SELECT = "select"
        const val PEN_OFF = "off"
        val PENS = listOf(PEN_MARK, PEN_SELECT, PEN_OFF)

        fun penLabel(v: String): String = when (v) {
            PEN_SELECT -> "Выделение"
            PEN_OFF -> "Как палец"
            else -> "Маркер"
        }

        // Как уходит страница: смахиванием из колоды, сдвигом (как было) или
        // растворяясь. Поворот вокруг корешка убран вместе с самим корешком.
        const val TURN_DECK = "deck"
        const val TURN_SLIDE = "slide"
        const val TURN_FADE = "fade"

        val PAGE_TURNS = listOf(TURN_DECK, TURN_SLIDE, TURN_FADE)

        // Разворот из двух страниц: на раскрытой книжке-телефоне и на планшете
        // одна полоса текста посреди экрана выглядит сиротливо.
        const val SPREAD_AUTO = "auto"
        const val SPREAD_ON = "on"
        const val SPREAD_OFF = "off"

        val SPREADS = listOf(SPREAD_AUTO, SPREAD_ON, SPREAD_OFF)

        fun spreadLabel(mode: String): String = when (mode) {
            SPREAD_AUTO -> "По экрану"
            SPREAD_ON -> "Две страницы"
            else -> "Одна страница"
        }

        // Тень под карточкой: у Правки её рисует стекло диска, здесь - сама
        // читалка, и владелец хотел крутить её силу.
        const val SHADOW_NONE = "none"
        const val SHADOW_SOFT = "soft"
        const val SHADOW_DEEP = "deep"

        val SHADOWS = listOf(SHADOW_NONE, SHADOW_SOFT, SHADOW_DEEP)

        fun shadowLabel(v: String): String = when (v) {
            SHADOW_NONE -> "Без тени"
            SHADOW_SOFT -> "Мягкая"
            else -> "Глубокая"
        }

        /** Ступени стола: насколько он темнее (на ночных темах светлее) бумаги. */
        const val TABLE_LIGHT = 0.45f
        const val TABLE_MID = 0.62f
        const val TABLE_DEEP = 0.8f

        val TABLES = listOf(TABLE_LIGHT, TABLE_MID, TABLE_DEEP)

        fun tableLabel(v: Float): String = when (v) {
            TABLE_LIGHT -> "Светлее"
            TABLE_MID -> "Средний"
            else -> "Темнее"
        }

        /** Ступени просвета с оборота: от едва заметного до сильного. */
        const val BLEED_FAINT = 0.25f
        const val BLEED_MID = 0.5f
        const val BLEED_STRONG = 0.75f
        const val BLEED_FULL = 1f

        val BLEED_LEVELS = listOf(BLEED_FAINT, BLEED_MID, BLEED_STRONG, BLEED_FULL)

        fun bleedLabel(v: Float): String = when (v) {
            BLEED_FAINT -> "Едва"
            BLEED_MID -> "Слабый"
            BLEED_STRONG -> "Заметный"
            else -> "Сильный"
        }

        // Перелистывание книжного вида - отдельно от карточек: у тех страница
        // едет вбок, у книги лист либо растворяется, либо загибается.
        const val BOOK_TURN_FADE = "fade"
        const val BOOK_TURN_CURL = "curl"

        val BOOK_TURNS = listOf(BOOK_TURN_CURL, BOOK_TURN_FADE)

        fun bookTurnLabel(v: String): String = when (v) {
            BOOK_TURN_CURL -> "Загиб под пальцем"
            else -> "Растворение"
        }

        /** Поля карточки от края экрана: сколько стола видно вокруг страницы. */
        val CARD_MARGINS = listOf(0, 6, 10, 14, 20)

        // Колонтитул в нижнем углу страницы. Он же был и в панели, но панель
        // прячется - а «где я в книге» хочется видеть всегда.
        const val FOOTER_NONE = "none"
        const val FOOTER_PAGE = "page"
        const val FOOTER_PERCENT = "percent"
        const val FOOTER_BOTH = "both"
        /** Как в типографской книге: автор и название сверху, номер внизу по центру. */
        const val FOOTER_BOOK = "book"

        val FOOTERS = listOf(FOOTER_BOOK, FOOTER_BOTH, FOOTER_PAGE, FOOTER_PERCENT, FOOTER_NONE)

        fun footerLabel(v: String): String = when (v) {
            FOOTER_BOOK -> "Как в книге"
            FOOTER_BOTH -> "Страница и процент"
            FOOTER_PAGE -> "Страница"
            FOOTER_PERCENT -> "Процент"
            else -> "Ничего"
        }

        fun pageTurnLabel(turn: String): String = when (turn) {
            TURN_DECK -> "Смахнуть"
            TURN_SLIDE -> "Сдвиг"
            else -> "Растворение"
        }

        private val KEY_API: Preferences.Key<String> = stringPreferencesKey("anthropic_api_key")
        private val KEY_LIB = stringPreferencesKey("library_uri")
        /** Дополнительные папки, через перевод строки: в URI его быть не может. */
        private val KEY_LIB_EXTRA = stringPreferencesKey("library_extra")
        private val KEY_PROFILE = stringPreferencesKey("profile")
        private val KEY_SKIP = intPreferencesKey("skip_sec")
        private val KEY_SPEED = floatPreferencesKey("speed")
        private val KEY_SPEAK = booleanPreferencesKey("speak_answers")
        private val KEY_PAUSE_ASK = booleanPreferencesKey("pause_while_asking")
        private val KEY_MARGIN = intPreferencesKey("spoiler_margin_sec")
        /** Старый тумблер «вся книга»; читается только ради переезда в askScope. */
        private val KEY_WHOLE = booleanPreferencesKey("whole_book_context")
        private val KEY_REWIND = booleanPreferencesKey("auto_rewind")
        private val KEY_SYNC = booleanPreferencesKey("sync_positions")
        private val KEY_RECAP_H = intPreferencesKey("recap_after_hours")
        private val KEY_SKIP_SILENCE = booleanPreferencesKey("skip_silence")
        private val KEY_R_FONT = stringPreferencesKey("reader_font")
        private val KEY_R_SIZE = intPreferencesKey("reader_size")
        private val KEY_R_LINE = floatPreferencesKey("reader_line")
        private val KEY_R_MARGIN = intPreferencesKey("reader_margin")
        private val KEY_R_JUSTIFY = booleanPreferencesKey("reader_justify")
        private val KEY_R_THEME = stringPreferencesKey("reader_theme")
        private val KEY_R_AWAKE = booleanPreferencesKey("reader_keep_awake")
        private val KEY_R_PAGED = booleanPreferencesKey("reader_paged")
        private val KEY_R_PAGE_STYLE = stringPreferencesKey("reader_page_style")
        private val KEY_R_PAGE_TURN = stringPreferencesKey("reader_page_turn")
        private val KEY_R_SPREAD = stringPreferencesKey("reader_spread")
        private val KEY_R_CARD_MARGIN = intPreferencesKey("reader_card_margin")
        private val KEY_R_SHADOW = stringPreferencesKey("reader_shadow")
        private val KEY_R_BEVEL = booleanPreferencesKey("reader_bevel")
        private val KEY_R_SHEEN = booleanPreferencesKey("reader_sheen")
        private val KEY_R_GRAIN = booleanPreferencesKey("reader_grain")
        private val KEY_R_TABLE = floatPreferencesKey("reader_table")
        private val KEY_R_BLEED = booleanPreferencesKey("reader_bleed")
        private val KEY_R_BLEED_LEVEL = floatPreferencesKey("reader_bleed_level")
        private val KEY_R_BOOK_TURN = stringPreferencesKey("reader_book_turn")
        private val KEY_R_BOOK_TILT = booleanPreferencesKey("reader_book_tilt")
        private val KEY_R_BOOK_RIBBON = booleanPreferencesKey("reader_book_ribbon")
        private val KEY_R_FOOTER = stringPreferencesKey("reader_footer")
        private val KEY_R_HYPHENS = booleanPreferencesKey("reader_hyphens")
        private val KEY_R_CANON = booleanPreferencesKey("reader_canon")
        private val KEY_R_SMALLCAPS = booleanPreferencesKey("reader_smallcaps")
        private val KEY_R_TYPOGRAPH = booleanPreferencesKey("reader_typograph")
        private val KEY_R_IMPERFECT = booleanPreferencesKey("reader_imperfect")
        private val KEY_R_INDENT = booleanPreferencesKey("reader_indent")
        private val KEY_R_EINK = booleanPreferencesKey("reader_eink")
        private val KEY_R_DEVICE = stringPreferencesKey("reader_device")
        private val KEY_R_VOLKEYS = booleanPreferencesKey("reader_volume_keys")
        private val KEY_R_FULLSCREEN = booleanPreferencesKey("reader_fullscreen")
        private val KEY_R_BRIGHTNESS = floatPreferencesKey("reader_brightness")
        private val KEY_R_WEIGHT = stringPreferencesKey("reader_weight")
        private val KEY_R_TAPS = stringPreferencesKey("reader_taps")
        private val KEY_R_TAPS2 = stringPreferencesKey("reader_taps2")
        private val KEY_R_SWIPE = booleanPreferencesKey("reader_swipe")
        private val KEY_R_ORIENT = stringPreferencesKey("reader_orientation")
        private val KEY_DEVICE_PRESET = intPreferencesKey("reader_device_preset")
        private val KEY_R_REFRESH = intPreferencesKey("reader_eink_refresh")
        private val KEY_R_PEN = stringPreferencesKey("reader_pen")
        private val KEY_UI_SCALE = floatPreferencesKey("ui_scale")
        private val KEY_UPD_URL = stringPreferencesKey("update_url")
        private val KEY_UPD_AUTO = booleanPreferencesKey("update_auto")
        private val KEY_REFINE = booleanPreferencesKey("refine_on_switch")
        // Ключи моделей переименованы при переходе на Опус 5.5: владелец велел
        // «везде Опус 5.5», а прежний выбор (Сонет на пересказ, Fable
        // советнику) лежит в старых ключах и перебивал бы заводскую.
        private val KEY_ASK_MODEL = stringPreferencesKey("ask_model_55")
        private val KEY_ASK_EFFORT = stringPreferencesKey("ask_effort")
        private val KEY_ASK_SCOPE = stringPreferencesKey("ask_scope")
        private val KEY_ASK_CACHE = booleanPreferencesKey("ask_cache")
        private val KEY_GUIDE_MODEL = stringPreferencesKey("guide_model_55")
        private val KEY_RECAP_MODEL = stringPreferencesKey("recap_model_55")
        private val KEY_RECAP_EFFORT = stringPreferencesKey("recap_effort")
        private val KEY_FLIBUSTA = stringPreferencesKey("flibusta_url")
        private val KEY_TTS_RATE = floatPreferencesKey("tts_rate")
        private val KEY_TTS_VOICE = stringPreferencesKey("tts_voice")
        private val KEY_TTS_SERVER = booleanPreferencesKey("tts_server")
        private val KEY_TTS_SERVER_VOICE = stringPreferencesKey("tts_server_voice")
        private val KEY_TTS_SERVER_LIVELY = booleanPreferencesKey("tts_server_lively")
        private val KEY_TTS_SERVER_URL = stringPreferencesKey("tts_server_url")
        private val KEY_ADVISE_MODEL = stringPreferencesKey("advise_model_55")
        private val KEY_ADVISE_EFFORT = stringPreferencesKey("advise_effort")
        private val KEY_ADVISE_WEB = booleanPreferencesKey("advise_web")
        private val KEY_CLOUD_URL = stringPreferencesKey("cloud_url")
        private val KEY_CLOUD_USER = stringPreferencesKey("cloud_user")
        private val KEY_CLOUD_PASS = stringPreferencesKey("cloud_pass")
        private val KEY_CLOUD_DIR = stringPreferencesKey("cloud_dir")
        private val KEY_CLOUD_SYNC = booleanPreferencesKey("cloud_sync")
        private val KEY_STREAM_MOBILE = stringPreferencesKey("stream_mobile")
        private val KEY_STREAM_CACHE = intPreferencesKey("stream_cache_mb")
        private val KEY_SHELF_LAYOUT = stringPreferencesKey("shelf_layout")
        // Новый ключ (08.10.2026): прежний «shelf_sort» помнил «последние» и
        // «по сериям» - с ним новый заводской порядок до владельца не доехал бы.
        private val KEY_SHELF_SORT = stringPreferencesKey("shelf_order")
        private val KEY_SHELF_GROUP = stringPreferencesKey("shelf_group")
        private val KEY_SHELF_ONLY = stringPreferencesKey("shelf_only")
        private val KEY_SHELF_ONLY_NAME = stringPreferencesKey("shelf_only_name")
        private val KEY_SHELF_ONLY_ON = booleanPreferencesKey("shelf_only_on")
        private val KEY_SHELF_WOOD = booleanPreferencesKey("shelf_wood")
        private val KEY_SHELF_SPINES = booleanPreferencesKey("shelf_spines")
        private val KEY_SHELF_MARKS = booleanPreferencesKey("shelf_marks")
        private val KEY_SHELF_LAMP = booleanPreferencesKey("shelf_lamp")
        private val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
        private val KEY_PARENT_PIN = stringPreferencesKey("parent_pin")
        private val KEY_PRESET_MARK = stringPreferencesKey("preset_mark")
    }
}

/**
 * Настройки глазами читалки. До 16.11.2026 здесь на электронной бумаге
 * подменялось почти всё (вид страницы, зерно, тени, кегль, бумага) - и
 * выбранное в «Виде» на Boox молча не применялось. Теперь это разовый набор
 * при выборе устройства (Settings.setReaderDevice, Settings.migrateDevicePreset),
 * а здесь осталось только неизбежное.
 */
fun Settings.Prefs.readerView(): Settings.Prefs =
    // С 16.11.2026 подменяется только то, без чего электронная бумага мерцает:
    // прокрутка (шлейф на каждом кадре) и загиб листа. Всё остальное, что ей
    // идёт, выставляет разовый набор устройства (Settings.setReaderDevice), а
    // дальше что выбрано - то и на экране.
    //
    // С 23.11.2026 ещё и то, что на e-ink не вид, а порча букв: «неровности
    // печати» (ореол краски размытой тенью, полоса под углом в доли градуса -
    // буквы пересчитываются по пикселям и мылятся, полупрозрачная краска по
    // словам), матовость и просвет оборота - серая сыпь по белому. Владелец
    // на Boox: «нечёткие буквы, небелая страница». В листе «Вид» на читалке
    // этих тумблеров нет, так что «выбрал, а не видно» не бывает.
    if (!readerEink) this
    else copy(
        readerPaged = true,
        readerBookTurn = Settings.BOOK_TURN_FADE,
        readerImperfect = false,
        readerGrain = false,
        readerBleed = false,
    )

/**
 * Похоже ли устройство на электронную книгу. По производителю и модели: у
 * e-ink читалок на Android своего признака в системе нет.
 */
object EinkDevice {
    private val MARKS = listOf(
        "onyx", "boox", "pocketbook", "kobo", "tolino", "boyue", "likebook", "meebook",
        "bigme", "moaan", "inkpalm", "hanvon", "dasung", "remarkable", "supernote", "ratta",
        "hisense a5", "hisense a7", "hisense a9", "hisense_a5", "hisense_a7", "hisense_a9",
    )

    val likely: Boolean by lazy {
        val id = listOf(android.os.Build.MANUFACTURER, android.os.Build.BRAND, android.os.Build.MODEL, android.os.Build.DEVICE)
            .joinToString(" ") { it.orEmpty() }.lowercase()
        MARKS.any { it in id }
    }
}
