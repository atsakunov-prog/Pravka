package ru.zf.slushalka.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Готовый набор для устройства семьи (29.11.2026, владелец: установочный файл
 * для читалки члена семьи, чтобы сразу там были вписаны его данные).
 *
 * Сборка для одного устройства кладёт в APK `assets/preset.json`
 * (`./gradlew … -PpresetDir=<папка с preset.json>`): кто слушает, имя
 * устройства, вход в домашнюю библиотеку, по желанию ключ Claude и вид
 * читалки. В репозитории этого файла нет и быть не должно - в нём пароль, а
 * репозиторий открытый. Сборка CI набора не содержит; самообновление поверх
 * ничего не теряет: набор к тому времени уже лежит в DataStore.
 *
 * Поля (все необязательные): profile, device, cloudUrl, cloudUser, cloudPass,
 * cloudDir («/» - корень сервера), apiKey, readerDevice (как [Settings.DEVICES]).
 */
object Preset {
    const val ASSET = "preset.json"

    /**
     * До первого экрана, синхронно: сверка, синк мест и полка с сервера
     * стартуют сразу и должны увидеть уже готовые имя и вход, а не пустые.
     * В обычной сборке файла нет - и вызов стоит одного списка assets.
     */
    fun apply(context: Context, settings: Settings) {
        val has = runCatching { context.assets.list("")?.contains(ASSET) == true }.getOrDefault(false)
        if (!has) return
        val json = runCatching {
            org.json.JSONObject(context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() })
        }.getOrNull() ?: return
        runCatching { runBlocking(Dispatchers.IO) { settings.fillPreset(json) } }
    }
}
