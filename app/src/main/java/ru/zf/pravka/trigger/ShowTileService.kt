package ru.zf.pravka.trigger

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import ru.zf.pravka.MainActivity

/**
 * Плитка «Правка» — переключатель кнопки с пером, только у Правки семьи (манифест, `familyOnly`). Владелец, 11.12.2026:
 * сначала «нажать „Показать Правку“, активно только на время zZz», в тот же день — «наоборот: горящая плашка — кнопка
 * видна, потухшая — не видна». Значит:
 * - горит — кнопка на экране; нажал — уснула на те же 30 минут, что и с крестика (`FamilyButton.sleep`), плитка
 *   погасла и пишет, до скольких. Без срока не прячем: забытая навсегда кнопка — это «Правка сломалась»;
 * - погасла — кнопка спит; нажал — проснулась;
 * - служба кнопки не работает (спецвозможности выключены) — плитка погасшая, нажатие открывает экран Правки, где
 *   шаг «Кнопка на экране» скажет, что включить.
 *
 * Имя класса прежнее (`ShowTileService`): у кого плитка уже стоит, она остаётся на своём месте в шторке.
 */
class ShowTileService : TileService() {

    // Стоит ли плитка в шторке — для шага «Шторка» на экране семьи (`FamilyTiles`).
    override fun onTileAdded() {
        super.onTileAdded()
        FamilyTiles.mark(this, ShowTileService::class.java, true)
    }

    override fun onTileRemoved() {
        super.onTileRemoved()
        FamilyTiles.mark(this, ShowTileService::class.java, false)
    }

    override fun onStartListening() {
        super.onStartListening()
        // Слушает — значит, стоит в шторке: так узнаём и про плитки, поставленные до `onTileAdded`.
        FamilyTiles.mark(this, ShowTileService::class.java, true)
        paint()
    }

    private fun paint() {
        val tile = qsTile ?: return
        val family = PravkaAccessibilityService.instance?.familyButton
        val until = FamilyButton.sleepUntil(this)
        tile.label = "Правка"
        tile.state = if (family != null && until == 0L) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                family == null -> "кнопка выключена"
                until > 0 -> "спит до ${FamilyButton.clock(until)}"
                else -> "кнопка на экране"
            }
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val family = PravkaAccessibilityService.instance?.familyButton
        when {
            family == null -> openApp()
            FamilyButton.sleepUntil(this) > 0 -> family.wake()
            else -> family.sleep()
        }
        paint()
    }

    private fun openApp() {
        // Сон без службы ничего не значит — снять, чтобы включённая кнопка не проснулась спящей.
        FamilyButton.clearSleep(this)
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
