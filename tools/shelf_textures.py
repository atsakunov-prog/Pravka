"""
Текстуры деревянных полок из картинок владельца (30.11.2026): он делает их в
другом ИИ, здесь они режутся, сшиваются без швов и ложатся в drawable-nodpi.

    wood_wall           задняя стенка - вертикальные доски ореха, плиткой
    wood_plank_1..4     доска полки - полоса дуба с волокном вдоль, без шва по длине
    book_pages_1..3     обрез страниц - вертикальные листы; на срез и верх книги
    cloth_1..2          ткань переплёта - только рельеф (светлое и тёмное с прозрачностью),
                        поверх любого цвета корешка
    leather_1..3        кожа переплёта - так же рельефом
    gold_<n>            золотое тиснение - отдельные узоры с прозрачным фоном

Запуск (numpy, scipy, Pillow - есть в conda whisperx):
    python tools/shelf_textures.py <папка с картинками>
Имена исходников - в SOURCES ниже (как их сохранил чат).
"""
import os
import sys

import numpy as np
from PIL import Image
from scipy import ndimage

OUT = os.path.join(os.path.dirname(__file__), '..', 'slushalka', 'src', 'main', 'res', 'drawable-nodpi')

SOURCES = {
    'wall': '474f2a7b',
    'planks': ['2fe37a93', '71ce9fe2', '72e4258e', '45cf4058'],
    'pages': ['88c7f87d', '07873ad7', '32deeaab'],
    'cloth': ['e89834b5', 'a44bb99c'],
    'leather': ['e7b771fc', '1c0dadae', 'cb42bc70'],
    # Золото на тёмном: синий лён (отдельные узоры), чёрная кожа (полосы).
    'gold': ['582dc24f', '2b1c6038', 'd270dd76'],
}


def load(folder, name):
    return np.asarray(Image.open(os.path.join(folder, name + '-image.jpg')).convert('RGB')).astype(np.float32)


def seamless(a, overlap, axis):
    """Сшить края по оси: последние overlap пикселей плавно переходят в первые, длина уменьшается на overlap."""
    a = np.moveaxis(a, axis, 0)
    n = a.shape[0]
    head = a[:overlap]
    tail = a[n - overlap:]
    w = np.linspace(0, 1, overlap, dtype=np.float32).reshape((-1,) + (1,) * (a.ndim - 1))
    # Плавная ступень, а не прямая: переход незаметнее.
    w = w * w * (3 - 2 * w)
    blended = tail * (1 - w) + head * w
    out = np.concatenate([a[overlap:n - overlap], blended], axis=0)
    return np.moveaxis(out, 0, axis)


def save(arr, name, quality=84, mode='RGB'):
    img = Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), mode)
    path = os.path.join(OUT, name + '.webp')
    img.save(path, 'WEBP', quality=quality, method=6, alpha_quality=70)
    print(name, img.size, os.path.getsize(path))


def resize(arr, w, h, mode='RGB'):
    return np.asarray(Image.fromarray(np.clip(arr, 0, 255).astype(np.uint8), mode).resize((w, h), Image.LANCZOS)).astype(np.float32)


def wall(folder):
    a = load(folder, SOURCES['wall'])
    a = seamless(seamless(a, 120, 0), 120, 1)
    save(resize(a, 1024, 1024), 'wood_wall', quality=82)


def planks(folder):
    for i, n in enumerate(SOURCES['planks'], 1):
        a = load(folder, n)
        # Доска без скруглённых краёв и сколов по периметру; у последней - белый фон вокруг.
        mn = a.min(axis=2)
        board = mn < 235
        ys, xs = np.where(board)
        y0, y1, x0, x1 = ys.min(), ys.max(), xs.min(), xs.max()
        m = 110
        a = a[y0 + m:y1 - m, x0 + m:x1 - m]
        # Полоса в полдоски по высоте - волокно вдоль полки.
        h = a.shape[0]
        top = int(h * 0.22)
        strip = a[top:top + int(h * 0.42)]
        strip = seamless(strip, 180, 1)
        # Дуб светлый, стенка - тёмный орех: доску чуть притушить.
        strip = strip * 0.80
        w = 1024
        save(resize(strip, w, round(strip.shape[0] * w / strip.shape[1])), f'wood_plank_{i}', quality=84)


def pages(folder):
    for i, n in enumerate(SOURCES['pages'], 1):
        a = load(folder, n)
        m = 120
        a = a[m:-m, m:-m]
        save(resize(a, 768, 768), f'book_pages_{i}', quality=82)


def relief(a, sigma, gain, cap, low=0.0):
    """Рельеф ткани или кожи - светлое белым, тёмное чёрным, с прозрачностью по силе."""
    lum = a @ np.array([0.299, 0.587, 0.114], np.float32)
    base = ndimage.gaussian_filter(lum, sigma, mode='wrap')
    hp = (lum - base) + low * (base - base.mean())
    k = np.clip(np.abs(hp) * gain / 255.0, 0, cap)
    # Цвет - плавный серый (светлее у выпуклого, темнее у впадин), а не скачок
    # белый-чёрный: так картинка сжимается в разы, а вид тот же - где рельефа
    # почти нет, почти нет и непрозрачности.
    v = np.clip(128 + hp * 6.0, 0, 255)
    return np.dstack([v, v, v, k * 255])


def cloth(folder):
    for i, n in enumerate(SOURCES['cloth'], 1):
        a = load(folder, n)
        # Нити крупные - без уменьшения, кусок 640 и сшивка.
        a = a[300:300 + 572, 300:300 + 572]
        a = seamless(seamless(a, 60, 0), 60, 1)
        save(relief(a, 5, 3.2, 0.38), f"cloth_{i}", quality=78, mode="RGBA")


def leather(folder):
    for i, n in enumerate(SOURCES['leather'], 1):
        a = load(folder, n)
        a = seamless(seamless(a, 160, 0), 160, 1)
        a = resize(a, 512, 512)
        # Тиснение и пятна кожи: и мелкое, и чуть крупного.
        save(relief(a, 18, 3.4, 0.6, low=0.35), f'leather_{i}', quality=86, mode='RGBA')


def gold(folder):
    k = 0
    for n in SOURCES['gold']:
        a = load(folder, n)
        r, g, b = a[..., 0], a[..., 1], a[..., 2]
        # Золото - тёплое и светлое; синий лён и чёрная кожа - нет.
        warm = (r - b)
        alpha = np.clip((warm - 38) / 46, 0, 1) * np.clip((r - 70) / 50, 0, 1)
        solid = alpha > 0.35
        # Длинные тонкие линии рамок - не узоры: убрать.
        lab, cnt = ndimage.label(solid)
        objs = ndimage.find_objects(lab)
        keep = np.zeros(cnt + 1, bool)
        for j, sl in enumerate(objs, 1):
            hh = sl[0].stop - sl[0].start
            ww = sl[1].stop - sl[1].start
            if hh >= 14 and not (ww > 900 and hh < 40):
                keep[j] = True
        mask = keep[lab]
        # Узор - группа соседних кусков.
        grp, gn = ndimage.label(ndimage.binary_dilation(mask, iterations=18))
        for sl in ndimage.find_objects(grp):
            hh = sl[0].stop - sl[0].start
            ww = sl[1].stop - sl[1].start
            if ww < 380 or hh < 60 or ww > 1980 or ww / hh < 2.2:
                continue
            ys = slice(max(0, sl[0].start - 4), sl[0].stop + 4)
            xs = slice(max(0, sl[1].start - 4), sl[1].stop + 4)
            al = alpha[ys, xs] * ndimage.binary_dilation(mask[ys, xs], iterations=3)
            al = ndimage.gaussian_filter(al, 0.6)
            rgb = a[ys, xs]
            k += 1
            piece = np.dstack([rgb, al * 255])
            w = min(512, piece.shape[1])
            h = round(piece.shape[0] * w / piece.shape[1])
            img = Image.fromarray(np.clip(piece, 0, 255).astype(np.uint8), 'RGBA').convert('RGBa').resize((w, h), Image.LANCZOS).convert('RGBA')
            path = os.path.join(OUT, f'gold_{k}.webp')
            img.save(path, 'WEBP', quality=88, method=6)
            print(f'gold_{k}', n, img.size, os.path.getsize(path))


if __name__ == '__main__':
    folder = sys.argv[1]
    what = sys.argv[2:] or ['wall', 'planks', 'pages', 'cloth', 'leather', 'gold']
    for w in what:
        globals()[w](folder)
