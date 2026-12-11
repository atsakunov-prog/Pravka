package ru.zf.pravka.trigger

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import ru.zf.pravka.BuildConfig
import ru.zf.pravka.MainActivity
import ru.zf.pravka.PravkaApp

/**
 * Плитка «Обновить Правку» в шторке — только у Правки семьи (владелец, 11.12.2026: «в шторку проверку
 * обновлений»; в манифесте она включена плейсхолдером `familyOnly`). Родным незачем искать кнопку внизу экрана
 * приложения: смахнул шторку, нажал — Правка открывается и сама проверяет, качает и зовёт установщик.
 *
 * Качает не плитка, а экран: двадцать мегабайт — это секунды, и человеку нужно видеть «Качаю… 40 %», а
 * установщик системы открывается только из окна на переднем плане. Подпись плитки — что известно без сети:
 * своя версия или «есть новая», если ежедневная проверка её уже видела.
 */
class UpdateTileService : TileService() {

    // Стоит ли плитка в шторке — для шага «Шторка» на экране семьи (`FamilyTiles`).
    override fun onTileAdded() {
        super.onTileAdded()
        FamilyTiles.mark(this, UpdateTileService::class.java, true)
    }

    override fun onTileRemoved() {
        super.onTileRemoved()
        FamilyTiles.mark(this, UpdateTileService::class.java, false)
    }

    override fun onStartListening() {
        super.onStartListening()
        // Слушает — значит, стоит в шторке: так узнаём и про плитки, поставленные до `onTileAdded`.
        FamilyTiles.mark(this, UpdateTileService::class.java, true)
        val tile = qsTile ?: return
        val updates = (application as? PravkaApp)?.updates
        val latest = updates?.state?.value?.latest
        val newer = latest != null && updates.isNewer(latest)
        // Две строки, а не «Обновить Правку» целиком: в узкой плитке шторки длинная подпись режется на «Прав..».
        tile.label = "Обновить"
        tile.state = if (newer) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (newer) "Правку: есть ${latest?.versionName}" else "Правку · ${BuildConfig.VERSION_NAME}"
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_CHECK_UPDATES, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this, 1, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
