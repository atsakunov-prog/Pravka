package ru.zf.slushalka.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import ru.zf.slushalka.SlushalkaApp
import ru.zf.slushalka.library.Book
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/*
 * Текстуры деревянных полок (30.11.2026): картинки владельца из другого ИИ,
 * нарезанные `tools/shelf_textures.py` - стенка, доски, обрез страниц, ткань
 * и кожа переплёта, золотое тиснение.
 */

/**
 * Картинки полок - одна копия на процесс. `imageResource` помнит картинку в
 * каждом месте вызова: десятки книг на экране держали бы десятки копий обреза.
 */
internal object ShelfTex {
    private val images = ConcurrentHashMap<String, ImageBitmap>()
    private val counts = ConcurrentHashMap<String, Int>()

    fun get(ctx: Context, name: String): ImageBitmap? {
        images[name]?.let { return it }
        val id = ctx.resources.getIdentifier(name, "drawable", ctx.packageName)
        if (id == 0) return null
        val opts = BitmapFactory.Options().apply { inScaled = false }
        val bmp = runCatching { BitmapFactory.decodeResource(ctx.resources, id, opts) }.getOrNull() ?: return null
        // Уровни уменьшения: обрез и доски рисуются в разы мельче картинки - без них рябь.
        bmp.setHasMipMap(true)
        return bmp.asImageBitmap().also { images[name] = it }
    }

    /** Сколько вариантов `prefix_1..N` есть в приложении. */
    fun count(ctx: Context, prefix: String): Int = counts.getOrPut(prefix) {
        var n = 0
        while (ctx.resources.getIdentifier("${prefix}_${n + 1}", "drawable", ctx.packageName) != 0) n++
        n
    }

    /** Вариант по номеру (постоянный для книги или полки), или null, если вариантов нет. */
    fun pick(ctx: Context, prefix: String, seed: Int): ImageBitmap? {
        val n = count(ctx, prefix)
        if (n == 0) return null
        return get(ctx, "${prefix}_${abs(seed) % n + 1}")
    }
}

/**
 * Текстура плиткой с натяжкой: на четырёхугольник в перспективе (верх книги,
 * срез страниц, верх доски) или просто плиткой со сдвигом и масштабом.
 * У каждого рисующего - своя: матрица меняется перед каждым рисованием.
 */
internal class PerspTex(img: ImageBitmap) {
    private val bitmap: Bitmap = img.asAndroidBitmap()
    private val shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    val brush: ShaderBrush = ShaderBrush(shader)
    val width: Int get() = bitmap.width
    val height: Int get() = bitmap.height
    private val m = Matrix()
    private val src = FloatArray(8)
    private val dst = FloatArray(8)

    /**
     * Прямоугольник картинки (sx0, sy0)-(sx1, sy1) - углами в a (sx0, sy0),
     * b (sx1, sy0), c (sx1, sy1), d (sx0, sy1). false - четырёхугольник
     * выродился (ребро в точку), рисовать нечем.
     */
    fun map(sx0: Float, sy0: Float, sx1: Float, sy1: Float, a: Offset, b: Offset, c: Offset, d: Offset): Boolean {
        src[0] = sx0; src[1] = sy0; src[2] = sx1; src[3] = sy0
        src[4] = sx1; src[5] = sy1; src[6] = sx0; src[7] = sy1
        dst[0] = a.x; dst[1] = a.y; dst[2] = b.x; dst[3] = b.y
        dst[4] = c.x; dst[5] = c.y; dst[6] = d.x; dst[7] = d.y
        if (!m.setPolyToPoly(src, 0, dst, 0, 4)) return false
        shader.setLocalMatrix(m)
        return true
    }

    /** Просто плиткой: масштаб и сдвиг (в пикселях рисунка). */
    fun tile(scale: Float, dx: Float, dy: Float): PerspTex {
        m.setScale(scale, scale)
        m.postTranslate(dx, dy)
        shader.setLocalMatrix(m)
        return this
    }
}

/** Текстура по имени или варианту - своя на каждого рисующего, картинка общая. */
@Composable
internal fun rememberTex(prefix: String, seed: Int): PerspTex? {
    val ctx = LocalContext.current
    return remember(prefix, seed) { ShelfTex.pick(ctx, prefix, seed)?.let { PerspTex(it) } }
}

@Composable
internal fun rememberTexNamed(name: String): PerspTex? {
    val ctx = LocalContext.current
    return remember(name) { ShelfTex.get(ctx, name)?.let { PerspTex(it) } }
}

/**
 * Переплёт книги - постоянный для книги: две из пяти в коже (с тиснением,
 * потёртостями), остальные в ткани. Рисуется поверх цвета корешка рельефом.
 */
internal class Binding(val tex: PerspTex, val leather: Boolean)

@Composable
internal fun rememberBinding(book: Book): Binding? {
    val ctx = LocalContext.current
    return remember(book.id) {
        val h = abs(book.id.hashCode() / 7)
        val leather = h % 5 < 2
        val img = if (leather) ShelfTex.pick(ctx, "leather", h / 5) else ShelfTex.pick(ctx, "cloth", h / 5)
        img?.let {
            // Нити ткани - мельче (на экране они в полтора миллиметра), узор кожи - крупнее.
            val t = PerspTex(it).tile(if (leather) 0.62f else 0.42f, (h % 389).toFloat(), (h % 541).toFloat())
            Binding(t, leather)
        }
    }
}

/** Картинка обложки книги - та же, что у плиток (кэш обложек), или null, пока не пришла. */
@Composable
internal fun rememberCover(app: SlushalkaApp, book: Book): Bitmap? {
    val tree = app.state.treeOf(book)
    val bitmap by produceState(Covers.cached(book.id), book.id) {
        value = Covers.cached(book.id)
            ?: tree?.let { runCatching { Covers.load(app, it, book, app.texts) }.getOrNull() }
    }
    return bitmap
}
