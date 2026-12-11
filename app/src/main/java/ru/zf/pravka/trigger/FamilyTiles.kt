package ru.zf.pravka.trigger

import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import ru.zf.pravka.PravkaApp
import ru.zf.pravka.R

/**
 * Плитки Правки семьи в шторке — «Обновить» и «Правка» (кнопка с пером видна / спит). Владелец, 11.12.2026: «у Наринэ нет в шторке ничего…
 * сделай такое разрешение и проследи, чтобы при установке такое запрашивало». Сама плитка в шторку не встаёт: до
 * Android 13 её перетаскивают руками (карандаш в шторке), с 13-го приложение может спросить системным окном
 * «Добавить плитку?» (`StatusBarManager.requestAddTileService`) — его и зовём.
 *
 * Спрашиваем сами один раз на установку, по очереди, при открытом экране Правки (окно показывается только
 * приложению на переднем плане). Ответ «не добавлять» — слово человека: больше сами не спрашиваем, остаётся кнопка
 * «Добавить в шторку» на экране семьи. Сбой (не на переднем плане, система занята) ответом не считается — спросим
 * при следующем открытии.
 *
 * Стоит ли плитка в шторке, знает только система: она зовёт у плитки `onTileAdded` / `onTileRemoved`, плитки
 * пишут это сюда ([mark]), экран семьи читает ([added]).
 */
internal object FamilyTiles {
    private const val PREFS = "family_tiles"
    private const val KEY_AUTO = "auto_asked"

    /** [label] — в системном окне «добавить плитку», [short] — как подписана сама плитка в шторке. */
    class Spec(val cls: Class<*>, val label: String, val short: String, val icon: Int)

    val ALL = listOf(
        Spec(UpdateTileService::class.java, "Обновить Правку", "Обновить", R.drawable.ic_tile_update),
        Spec(ShowTileService::class.java, "Кнопка Правки", "Правка", R.drawable.ic_mode_pravka),
    )

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mark(c: Context, cls: Class<*>, on: Boolean) = prefs(c).edit().putBoolean(cls.name, on).apply()

    fun added(c: Context, cls: Class<*>): Boolean = prefs(c).getBoolean(cls.name, false)

    fun allAdded(c: Context): Boolean = ALL.all { added(c, it.cls) }

    /** Системное окно есть с Android 13; раньше — только руками. */
    val canAsk: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** Сами, один раз на установку: при первом открытии и после обновления, где этого ещё не было. */
    fun askOnce(activity: Activity, onDone: () -> Unit = {}) {
        if (!canAsk || prefs(activity).getBoolean(KEY_AUTO, false) || allAdded(activity)) return
        askAll(activity, auto = true, onDone = onDone)
    }

    /** Окно уже спрашивает: возврат в Правку (onResume) не должен начать вторую очередь поверх первой. */
    private var busy = false

    /** По очереди: второе окно — после ответа на первое, два разом система не покажет. */
    fun askAll(activity: Activity, auto: Boolean = false, onDone: () -> Unit = {}) {
        if (!canAsk || busy) return
        busy = true
        val left = ALL.filterNot { added(activity, it.cls) }
        fun next(i: Int, answered: Boolean) {
            if (i >= left.size) {
                busy = false
                if (auto && answered) prefs(activity).edit().putBoolean(KEY_AUTO, true).apply()
                onDone()
                return
            }
            ask(activity, left[i]) { gotAnswer -> next(i + 1, answered || gotAnswer) }
        }
        next(0, false)
    }

    /** [done] получает true, если человек ответил сам (или плитка уже стояла), false — если окно не показали. */
    private fun ask(activity: Activity, spec: Spec, done: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return done(false)
        val sbm = activity.getSystemService(StatusBarManager::class.java) ?: return done(false)
        val log = (activity.application as? PravkaApp)?.eventLog
        runCatching {
            sbm.requestAddTileService(
                ComponentName(activity, spec.cls),
                spec.label,
                Icon.createWithResource(activity, spec.icon),
                activity.mainExecutor,
            ) { result ->
                val answered = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                        mark(activity, spec.cls, true)
                        true
                    }
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> true
                    else -> false
                }
                log?.add("шторка: «${spec.label}» — ответ $result")
                done(answered)
            }
        }.onFailure {
            log?.add("шторка: «${spec.label}» — не спросить: ${it.message}")
            done(false)
        }
    }
}
