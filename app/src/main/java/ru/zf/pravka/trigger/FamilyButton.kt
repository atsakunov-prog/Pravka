package ru.zf.pravka.trigger

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import ru.zf.pravka.ui.Feedback
import ru.zf.pravka.ui.Haptics

/**
 * Кнопка Правки семьи умеет уступать экран (владелец, 11.12.2026):
 * - «при дабл-клике сжатие на 15 минут до маленькой П» — двойной тап делает кнопку маленькой буквой «П», второй
 *   двойной тап или 15 минут возвращают её; маленькая работает как обычная;
 * - «внизу посередине такой крестик, и если я туда перетаскиваю, то кнопка на 30 минут исчезает» — `SleepTarget`;
 *   вернуть раньше и спрятать без крестика — плитка «Правка» в шторке (`ShowTileService`): горит — кнопка видна.
 *
 * Сроки — в SharedPreferences, а не в памяти: службу система перезапускает когда хочет, и уснувшая кнопка не должна
 * проснуться от этого раньше срока (или не проснуться вовсе). Плитка читает тот же срок ([sleepUntil]).
 */
internal class FamilyButton(
    private val service: PravkaAccessibilityService,
    private val fab: FloatingButtonController,
) {
    companion object {
        const val MINI_MS = 15 * 60_000L
        const val SLEEP_MS = 30 * 60_000L
        private const val PREFS = "family_button"
        private const val KEY_SLEEP = "sleep_until"
        private const val KEY_MINI = "mini_until"

        private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        private fun until(c: Context, key: String): Long =
            prefs(c).getLong(key, 0L).let { if (it > System.currentTimeMillis()) it else 0L }

        /** До какого времени кнопка спит (мс); 0 — не спит. */
        fun sleepUntil(c: Context): Long = until(c, KEY_SLEEP)

        /** Снять сон без службы (плитка, когда служба выключена): нечего будить, но и спать незачем. */
        fun clearSleep(c: Context) = prefs(c).edit().remove(KEY_SLEEP).apply()

        fun clock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

        fun refreshTile(c: Context) {
            runCatching { TileService.requestListeningState(c, ComponentName(c, ShowTileService::class.java)) }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val wakeUp = Runnable { wake() }
    private val grow = Runnable { setMini(false) }
    private var mini = false

    /** Повесить жесты на кнопку и вернуть то, что было до перезапуска службы. */
    fun start() {
        fab.onDoubleTap = { toggleMini() }
        fab.onSleepDrop = { sleep() }
        until(service, KEY_MINI).takeIf { it > 0 }?.let { applyMini(it) }
        sleepUntil(service).takeIf { it > 0 }?.let { applySleep(it) }
        refreshTile(service)
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
        // Службы больше нет — плитка «Правка» должна погаснуть, а не гореть «кнопка на экране».
        refreshTile(service)
    }

    private fun toggleMini() {
        if (mini) {
            setMini(false)
        } else {
            val until = System.currentTimeMillis() + MINI_MS
            prefs(service).edit().putLong(KEY_MINI, until).apply()
            applyMini(until)
            Feedback.toast(service, "Маленькая до ${clock(until)}. Двойной тап — вернуть")
        }
        Haptics.start(service)
    }

    private fun applyMini(until: Long) {
        mini = true
        fab.setMini(true)
        handler.removeCallbacks(grow)
        handler.postDelayed(grow, (until - System.currentTimeMillis()).coerceAtLeast(0))
    }

    private fun setMini(on: Boolean) {
        if (!on) {
            handler.removeCallbacks(grow)
            prefs(service).edit().remove(KEY_MINI).apply()
        }
        mini = on
        fab.setMini(on)
    }

    /** Уснуть на [SLEEP_MS]: с крестика внизу или с горящей плитки «Правка» в шторке. */
    fun sleep() {
        val until = System.currentTimeMillis() + SLEEP_MS
        prefs(service).edit().putLong(KEY_SLEEP, until).apply()
        applySleep(until)
        Haptics.start(service)
        Feedback.toast(service, "Правка спит до ${clock(until)}. Вернуть раньше — плитка «Правка» в шторке", long = true)
        refreshTile(service)
    }

    private fun applySleep(until: Long) {
        fab.hideMenu()
        fab.setSleeping(true)
        handler.removeCallbacks(wakeUp)
        handler.postDelayed(wakeUp, (until - System.currentTimeMillis()).coerceAtLeast(0))
    }

    /** Проснуться: по сроку или с плитки «Показать Правку». */
    fun wake() {
        handler.removeCallbacks(wakeUp)
        clearSleep(service)
        fab.setSleeping(false)
        refreshTile(service)
    }
}
