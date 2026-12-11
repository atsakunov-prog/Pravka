package ru.zf.pravka.provider

import org.json.JSONObject
import ru.zf.pravka.data.Settings

/**
 * Куда идёт запрос Claude и как читать отказ (Правка семьи, 11.12.2026, `docs/family.md`). У владельца — прямо в
 * Anthropic своим ключом; у семьи ключа нет: маркер [Settings.HOME_CLAUDE] ведёт запрос на дверь Дел `/api/claude`
 * токеном устройства, ключ остаётся дома. Отдельно от [ClaudeProvider], чтобы дорогу проверял простой тест.
 */
internal object ClaudeHome {

    const val ANTHROPIC = "https://api.anthropic.com/v1/messages"

    /** Адрес и заголовок входа: `x-api-key` у владельца, `Authorization: Bearer` у двери дома. */
    data class Endpoint(val url: String, val authHeader: String, val authValue: String) {
        val home: Boolean get() = authHeader == "Authorization"
    }

    /** [door] — адрес Дел и токен устройства (`DelaSync.link`), null — телефон к дому не подключён. */
    fun endpoint(apiKey: String, door: Pair<String, String>?): Endpoint {
        if (apiKey != Settings.HOME_CLAUDE) return Endpoint(ANTHROPIC, "x-api-key", apiKey)
        val (url, token) = door ?: throw ClaudeProvider.ApiException(
            "Телефон не подключён к дому: чистит текст домашний сервер. Открой Правку и подключи её к дому."
        )
        return Endpoint(url.trimEnd('/') + "/api/claude", "Authorization", "Bearer $token")
    }

    /**
     * Отказ двери дома словами: сервер отвечает в форме Anthropic, но 401 и 403 тут про телефон, а не про ключ, — семье
     * не нужно «проверь API-ключ», ключа у неё нет.
     */
    fun error(code: Int, body: String): String {
        val msg = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull()
        return when (code) {
            401 -> "Дом не узнал телефон — подключи Правку к дому заново."
            403 -> msg ?: "Дом не пускает этот телефон к Claude."
            429 -> msg ?: "На сегодня чисток хватит — завтра снова."
            in 500..599 -> "Домашний сервер не дозвался Claude ($code)" + (msg?.let { ": $it" } ?: "") + ". Попробуй ещё раз."
            else -> "Дом ответил $code" + (msg?.let { ": $it" } ?: "")
        }
    }
}
