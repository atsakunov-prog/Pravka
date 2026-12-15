package ru.zf.pravka.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import ru.zf.pravka.R
import ru.zf.pravka.core.PhoneCal
import ru.zf.pravka.trigger.CalendarPilot

/**
 * Календари телефона — в Дела, помощнику (15.12.2026, `docs/dela.md` «Календарь телефона — помощнику»). Что уходит —
 * `core/PhoneCal.kt`; здесь чтение `CalendarContract.Instances`, отправка `cal.put` мимо очереди и вопрос о доступе.
 *
 * Работает только у человека с помощником ([tick] зовёт служба, когда `settings.helper` не пуст) и только с флагом
 * `cal` сервера: `cal.put` ЗАМЕНЯЕТ окно календаря своего владельца, а календарь владельца Дел кладёт зеркало Google
 * службы встреч — телефон владельца туда писать не должен.
 *
 * Когда: тиком службы (раз в ~5 минут) и через [DEBOUNCE_MS] после изменения календаря (наблюдатель за
 * `CalendarContract.Events`). Не поменялось — не шлём, но раз в [REFRESH_MS] освежаем: вид `cal` считает присылку
 * старше получаса устаревшей. Очередь не нужна: следующая присылка всё равно целиком заменит окно.
 */
class PhoneCalSync(
    private val ctx: Context,
    private val sync: DelaSync,
    private val features: () -> Collection<String>,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
) {
    companion object {
        private const val PREFS = "pravka_internal"
        private const val KEY_SENT = "phone_cal_sent"
        private const val KEY_SENT_AT = "phone_cal_sent_at"
        private const val KEY_ASKED_AT = "phone_cal_asked_at"
        const val REFRESH_MS = 20 * 60_000L
        private const val DEBOUNCE_MS = 20_000L
        /** Нет доступа — спросить уведомлением, но не чаще раза в три дня: отказ — тоже ответ. */
        private const val ASK_EVERY_MS = 3 * 86_400_000L
        private const val CHANNEL = "pravka-phone-cal"
        const val FEATURE_CAL = "cal"
    }

    private val mutex = Mutex()
    private val prefs get() = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _line = MutableStateFlow("")
    /** Последнее, что случилось, — строкой для «Кнопок» в настройках. */
    val line: StateFlow<String> = _line
    @Volatile private var observer: ContentObserver? = null
    @Volatile private var pending: Job? = null

    fun hasPermission(): Boolean = CalendarPilot.hasPermission(ctx)

    /** Положить окно, если оно поменялось (или давно не освежали); [force] — всё равно. Нет доступа — спросить. */
    suspend fun tick(force: Boolean = false) = mutex.withLock {
        if (sync.link.value == null || FEATURE_CAL !in features()) return@withLock
        if (!hasPermission()) {
            unwatch()
            _line.value = "нет доступа к календарю"
            maybeAsk()
            return@withLock
        }
        watch()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val (a, b) = PhoneCal.window(today)
        val events = withContext(Dispatchers.IO) {
            read(a.atStartOfDay(zone).toInstant().toEpochMilli(), b.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        }
        val op = PhoneCal.putOp(events, today, zone)
        val fp = PhoneCal.fingerprint(op)
        val now = System.currentTimeMillis()
        if (!force && fp == prefs.getString(KEY_SENT, null) && now - prefs.getLong(KEY_SENT_AT, 0) < REFRESH_MS) {
            return@withLock
        }
        val n = op.getJSONArray("events").length()
        val r = runCatching { sync.rawOps(JSONArray().put(op)).optJSONObject(0) }.getOrElse { e ->
            _line.value = "не ушло: ${e.message}"
            log("календарь телефона → Дела: не ушло — ${e.message}")
            return@withLock
        }
        if (r?.optBoolean("ok") != true) {
            _line.value = "сервер не принял: ${r?.optString("error").orEmpty()}"
            log("календарь телефона → Дела: сервер не принял — ${r?.optString("error")}")
            return@withLock
        }
        prefs.edit().putString(KEY_SENT, fp).putLong(KEY_SENT_AT, now).apply()
        _line.value = "помощник видит событий: $n (с $a по $b)"
        if (r.optInt("changed") > 0 || r.optInt("removed") > 0 || force) {
            log("календарь телефона → Дела: $n событий, изменено ${r.optInt("changed")}, убрано ${r.optInt("removed")}")
        }
    }

    /** Вхождения видимых календарей в [from, to). Без названий в журнал: календарь — личное. */
    private fun read(from: Long, to: Long): List<PhoneCal.Event> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
        android.content.ContentUris.appendId(uri, from)
        android.content.ContentUris.appendId(uri, to)
        val proj = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            CalendarContract.Instances.AVAILABILITY,
            CalendarContract.Instances.STATUS,
            CalendarContract.Instances.VISIBLE,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.OWNER_ACCOUNT,
        )
        val out = ArrayList<PhoneCal.Event>()
        ctx.contentResolver.query(uri.build(), proj, null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
            while (c.moveToNext()) {
                if (c.getInt(9) != 1) continue
                out.add(
                    PhoneCal.Event(
                        eventId = c.getLong(0),
                        title = c.getString(1).orEmpty(),
                        location = c.getString(2).orEmpty(),
                        begin = c.getLong(3),
                        end = c.getLong(4),
                        allDay = c.getInt(5) == 1,
                        declined = c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                        free = c.getInt(7) == CalendarContract.Events.AVAILABILITY_FREE,
                        canceled = c.getInt(8) == CalendarContract.Events.STATUS_CANCELED,
                        calendar = c.getString(10).orEmpty(),
                        owner = c.getString(11).orEmpty(),
                    )
                )
            }
        }
        return out
    }

    /** Календарь поменялся (завели, перенесли, пришло приглашение) — через [DEBOUNCE_MS] положить окно. */
    private fun watch() {
        if (observer != null) return
        val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                pending?.cancel()
                pending = scope.launch {
                    delay(DEBOUNCE_MS)
                    runCatching { tick() }
                }
            }
        }
        runCatching {
            ctx.contentResolver.registerContentObserver(CalendarContract.Events.CONTENT_URI, true, o)
            observer = o
        }
    }

    /** Помощника сняли или доступ отозвали — не слушать календарь. */
    fun unwatch() {
        pending?.cancel()
        observer?.let { runCatching { ctx.contentResolver.unregisterContentObserver(it) } }
        observer = null
    }

    /** Спросить доступ уведомлением: тап — прозрачное окно с вопросом Android ([ru.zf.pravka.trigger.CalPermissionActivity]). */
    private fun maybeAsk() {
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_ASKED_AT, 0) < ASK_EVERY_MS) return
        prefs.edit().putLong(KEY_ASKED_AT, now).apply()
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Помощник: календарь", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(
                ctx, "phone-cal-ask".hashCode(),
                Intent(ctx, ru.zf.pravka.trigger.CalPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val text = "Разреши Правке читать календарь телефона — помощник будет знать, когда ты занята. Только чтение."
            val n = Notification.Builder(ctx, CHANNEL)
                .setContentTitle("Помощнику нужен твой календарь")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setSmallIcon(R.drawable.ic_tile)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            nm.notify("phone-cal-ask".hashCode(), n)
            log("календарь телефона: спросил доступ уведомлением")
        }.onFailure { e -> log("календарь телефона: уведомление не показалось — ${e.message}") }
    }

    /** Доступ только что дали ([ru.zf.pravka.trigger.CalPermissionActivity]) — сразу положить окно. */
    fun granted() {
        scope.launch { runCatching { tick(force = true) } }
    }
}
