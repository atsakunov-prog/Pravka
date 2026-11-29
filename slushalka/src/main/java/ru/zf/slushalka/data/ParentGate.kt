package ru.zf.slushalka.data

import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Родительский код (29.11.2026, владелец: на детской Слушалке «при любой
 * просьбе что-то сделать с Claude она говорит: введите код родительского
 * доступа»).
 *
 * Код тот же, что у настроек Genius: соль и хеш PBKDF2 приезжают набором
 * устройства ([Preset]), сам код в приложении не хранится. Пока код задан,
 * каждый платный запрос к Claude ([ru.zf.slushalka.ask.ClaudeClient]: вопрос,
 * пересказ, справочник, поиск по смыслу, разговор, советник) и заказ разбора
 * на сервере ждут его; окно с цифрами показывает MainActivity по [asking].
 * Верный код открывает Claude на 15 минут - как ключ настроек в Genius: вечер
 * вопросов с ребёнком не превращается в ввод кода на каждую реплику.
 */
class ParentGate(private val settings: Settings) {

    private val _asking = MutableStateFlow(false)

    /** Ждём код: окно с цифрами поверх любого экрана. */
    val asking: StateFlow<Boolean> = _asking

    @Volatile private var openUntil = 0L
    private var waiter: CompletableDeferred<Boolean>? = null
    private val lock = Mutex()
    private var fails = 0
    private var blockedUntil = 0L

    /** Код задан на этом устройстве. */
    val enabled: Boolean get() = settings.now().parentPin.isNotBlank()

    /** Claude сейчас можно звать без кода. */
    val open: Boolean get() = !enabled || System.currentTimeMillis() < openUntil

    /**
     * Пропустить к Claude: сразу, если кода нет или он недавно введён; иначе
     * ждём ответа окна. Несколько запросов разом ждут одного окна.
     */
    suspend fun pass(): Boolean {
        if (open) return true
        val wait = lock.withLock {
            waiter?.takeIf { it.isActive } ?: CompletableDeferred<Boolean>().also {
                waiter = it
                _asking.value = true
            }
        }
        return wait.await()
    }

    /** Проверить код из окна: null - верно, Claude открыт; иначе что сказать. */
    suspend fun tryPin(pin: String): String? {
        val err = verify(pin)
        if (err != null) return err
        openUntil = System.currentTimeMillis() + OPEN_MS
        finish(true)
        return null
    }

    /** Окно закрыли без кода - запрос не уходит. */
    fun cancel() = finish(false)

    /** Снять код с устройства - только тем же кодом. null - снят. */
    suspend fun remove(pin: String): String? {
        val err = verify(pin)
        if (err != null) return err
        settings.setParentPin("")
        finish(true)
        return null
    }

    private suspend fun verify(pin: String): String? {
        val now = System.currentTimeMillis()
        if (now < blockedUntil) return "Много неверных попыток - подожди минуту"
        // PBKDF2 на 200 тысяч кругов - доля секунды на телефоне, на читалке
        // дольше: не на главном потоке.
        val ok = withContext(Dispatchers.Default) { check(settings.now().parentPin, pin) }
        if (ok) {
            fails = 0
            return null
        }
        fails++
        if (fails >= MAX_FAILS) {
            fails = 0
            blockedUntil = now + BLOCK_MS
        }
        return "Код неверный"
    }

    private fun finish(passed: Boolean) {
        _asking.value = false
        waiter?.complete(passed)
        waiter = null
    }

    companion object {
        const val OPEN_MS = 15 * 60_000L
        private const val MAX_FAILS = 5
        private const val BLOCK_MS = 60_000L

        /** Что видит экран, когда код не ввели. */
        const val LOCKED = "Без кода родительского доступа Claude не отвечает."

        /**
         * Сверка кода с «pbkdf2:<итераций>:<соль hex>:<хеш hex>» - ровно как
         * Genius: PBKDF2-HMAC-SHA256, длина ключа - длина хеша.
         */
        fun check(stored: String, pin: String): Boolean {
            val parts = stored.split(':')
            if (parts.size != 4 || parts[0] != "pbkdf2" || pin.isEmpty()) return false
            val iter = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return false
            val salt = hex(parts[2]) ?: return false
            val want = hex(parts[3])?.takeIf { it.isNotEmpty() } ?: return false
            val spec = PBEKeySpec(pin.toCharArray(), salt, iter, want.size * 8)
            val got = runCatching {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            }.getOrNull() ?: return false
            spec.clearPassword()
            return MessageDigest.isEqual(got, want)
        }

        private fun hex(s: String): ByteArray? {
            if (s.length % 2 != 0) return null
            return runCatching { ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() } }.getOrNull()
        }
    }
}
