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
 * cloudDir («/» - корень сервера), apiKey, readerDevice (как [Settings.DEVICES]),
 * parentPin - родительский код солью и хешем, {"iter", "salt", "hash"}, как PIN
 * настроек Genius ([ParentGate]). Набор применяется один раз (по отпечатку):
 * снятое в настройках не возвращается при следующем запуске.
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
        val text = runCatching {
            context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull() ?: return
        val json = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return
        // Отпечаток набора: тот же набор второй раз не применяется (Settings.fillPreset).
        val mark = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(16)
        runCatching { runBlocking(Dispatchers.IO) { settings.fillPreset(json, mark) } }
    }
}
