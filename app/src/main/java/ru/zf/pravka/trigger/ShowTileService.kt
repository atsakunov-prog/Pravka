package ru.zf.pravka.trigger

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Плитка «Показать Правку» — только у Правки семьи (манифест, `familyOnly`). Владелец, 11.12.2026: кнопку, уснувшую
 * на крестике, «если хочешь вернуть раньше — открыть шторку и нажать „Показать Правку“ (активно только на время
 * zZz)». Пока кнопка не спит, плитка серая (STATE_UNAVAILABLE) и нажатие ничего не делает.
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
        val until = FamilyButton.sleepUntil(this)
        // Две строки: «Показать Правку» одной строкой узкая плитка режет.
        tile.label = "Показать"
        tile.state = if (until > 0) Tile.STATE_ACTIVE else Tile.STATE_UNAVAILABLE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (until > 0) "Правку · спит до ${FamilyButton.clock(until)}" else "Правку"
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (FamilyButton.sleepUntil(this) == 0L) return
        val family = PravkaAccessibilityService.instance?.familyButton
        if (family != null) family.wake() else FamilyButton.clearSleep(this)
        paint()
    }
}
