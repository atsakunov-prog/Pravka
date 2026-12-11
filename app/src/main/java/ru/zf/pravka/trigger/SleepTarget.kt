package ru.zf.pravka.trigger

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.hypot
import ru.zf.pravka.ui.Haptics

/**
 * Крестик внизу посередине, пока кнопку Правки семьи везут пальцем (владелец, 11.12.2026: «как делают — внизу
 * посередине такой крестик, и если я туда перетаскиваю, то кнопка на 30 минут исчезает»). Сам ничего не решает:
 * показывает мишень, загорается, когда центр кнопки над ней, и отвечает «попал ли» ([hit]). Сон — `FamilyButton`.
 *
 * Окно не принимает касаний (FLAG_NOT_TOUCHABLE): палец всё это время у кнопки, мишень — только картинка. Координаты
 * те же, что у окна кнопки (TOP|START того же WindowManager), поэтому центр кнопки сравнивается с центром мишени
 * без пересчётов.
 */
internal class SleepTarget(
    private val context: Context,
    private val windowManager: WindowManager,
    private val screenSize: () -> Pair<Int, Int>,
) {
    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    /** Окно с запасом под загоревшийся кружок: раздутый масштабом вида, он срезался краями окна в квадрат. */
    private val size get() = dp(84)
    /** Над полосой жестов: у нижнего края палец и так соскальзывает. */
    private val bottomGap get() = dp(96)

    private var view: Cross? = null
    private var params: WindowManager.LayoutParams? = null
    var shown = false
        private set
    private var hot = false

    private fun centre(): Pair<Int, Int> {
        val (w, h) = screenSize()
        return w / 2 to (h - bottomGap - size / 2)
    }

    fun show() {
        if (shown) return
        val (cx, cy) = centre()
        val v = view ?: Cross(context).also { view = it }
        val p = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = cx - size / 2
            y = cy - size / 2
        }
        params = p
        hot = false
        v.hot = false
        v.alpha = 0f
        v.scaleX = 0.6f
        v.scaleY = 0.6f
        shown = runCatching { windowManager.addView(v, p) }.isSuccess
        if (shown) v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).start()
    }

    /** Центр кнопки ([cx], [cy]) над мишенью — загореться и дрогнуть один раз. */
    fun hover(cx: Int, cy: Int) {
        val v = view ?: return
        if (!shown) return
        val now = hit(cx, cy)
        if (now == hot) return
        hot = now
        v.hot = now
        v.invalidate()
        if (now) Haptics.tick(context)
    }

    /** Попал: центр кнопки ближе 70 dp к центру мишени — по пальцу, а не по пикселю. */
    fun hit(cx: Int, cy: Int): Boolean {
        val (x, y) = centre()
        return hypot((cx - x).toFloat(), (cy - y).toFloat()) < dp(70)
    }

    fun hide() {
        if (!shown) return
        shown = false
        hot = false
        view?.let { v -> runCatching { windowManager.removeView(v) } }
    }

    /** Тёмный кружок с белым крестом; над ним кнопка — красный. Рисуется, а не пишется: «×» в шрифте сидит не по центру. */
    private class Cross(context: Context) : View(context) {
        var hot = false
        private val d = context.resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF7F3EA.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f * d
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val c = width / 2f
            // Спокойный — 32 dp радиусом, загоревшийся — во всё окно: растёт рисунок, а не вид.
            val r = if (hot) c else c * 0.76f
            fill.color = if (hot) FloatingButtonController.REC_RED else 0xCC1E1B16.toInt()
            canvas.drawCircle(c, c, r, fill)
            val a = r * 0.36f
            val x = c
            val y = c
            canvas.drawLine(x - a, y - a, x + a, y + a, stroke)
            canvas.drawLine(x + a, y - a, x - a, y + a, stroke)
        }
    }
}
