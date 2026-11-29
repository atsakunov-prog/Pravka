"""
Текстуры дерева для деревянных полок Слушалки (29.11.2026).

Владелец: «дерево должно быть чуть более настоящим - со сколами,
изменениями». Рисованные линиями волокна выглядели обоями; здесь - текстуры
по шуму: волокна с завихрениями, сучки, стыки досок, царапины, потёртости,
неровный цвет. Обе бесшовные по горизонтали (стенка - и по вертикали):
приложение кладёт их плиткой.

Запуск (нужны numpy и Pillow - есть в conda whisperx):
    python tools/wood_textures.py
Пишет slushalka/src/main/res/drawable-nodpi/wood_wall.webp и wood_plank.webp.
"""
import os
import numpy as np
from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), '..', 'slushalka', 'src', 'main', 'res', 'drawable-nodpi')


def vnoise(h, w, cy, cx, rng):
    """Периодический шум значений: сетка cy×cx, сглаженная, стык не виден."""
    g = rng.random((cy, cx))
    ys = np.arange(h) * cy / h
    xs = np.arange(w) * cx / w
    y0 = np.floor(ys).astype(int)
    x0 = np.floor(xs).astype(int)
    fy = ys - y0
    fx = xs - x0
    fy = fy * fy * (3 - 2 * fy)
    fx = fx * fx * (3 - 2 * fx)
    y1 = (y0 + 1) % cy
    x1 = (x0 + 1) % cx
    a = g[np.ix_(y0, x0)]
    b = g[np.ix_(y0, x1)]
    c = g[np.ix_(y1, x0)]
    d = g[np.ix_(y1, x1)]
    top = a + (b - a) * fx[None, :]
    bot = c + (d - c) * fx[None, :]
    return top + (bot - top) * fy[:, None]


def fbm(h, w, cy, cx, octaves, rng):
    out = np.zeros((h, w))
    amp = 1.0
    total = 0.0
    for i in range(octaves):
        out += amp * vnoise(h, w, cy * 2 ** i, cx * 2 ** i, rng)
        total += amp
        amp *= 0.5
    return out / total


def wrap_dist(a, b, period):
    d = np.abs(a - b)
    return np.minimum(d, period - d)


def grain(h, w, along_y, rng, rings, warp_amp, knots):
    """
    Волокна: синусоида поперёк волокна, сдвинутая шумом (завихрения), плюс
    тонкие прожилки вдоль волокна и сучки. along_y - волокно вертикальное.
    """
    yy, xx = np.mgrid[0:h, 0:w].astype(float)
    if along_y:
        warp = (fbm(h, w, 3, 6, 4, rng) - 0.5) * warp_amp
        u = xx + warp
        period = w
        fibers = fbm(h, w, 2, 96, 3, rng)
    else:
        warp = (fbm(h, w, 6, 3, 4, rng) - 0.5) * warp_amp
        u = yy + warp
        period = h
        fibers = fbm(h, w, 48, 2, 3, rng)
    # Сучки: искривляют волокно вокруг себя и темнеют кольцами.
    knot_dark = np.zeros((h, w))
    for (ky, kx, r) in knots:
        dy = wrap_dist(yy, ky, h)
        dx = wrap_dist(xx, kx, w)
        dist = np.sqrt(dy * dy + dx * dx)
        bump = np.exp(-(dist / (r * 2.2)) ** 2)
        u = u + bump * r * 1.6 * np.sign((xx - kx) if along_y else (yy - ky) + 1e-6)
        knot_dark += np.exp(-(dist / r) ** 2) * 0.55 + 0.25 * np.exp(-(dist / (r * 1.6)) ** 2) * (0.5 + 0.5 * np.sin(dist * 1.3))
    lines = np.sin(u * 2 * np.pi * rings / period)
    # Годовые кольца - резче с одной стороны, как у настоящего волокна.
    lines = np.sign(lines) * np.abs(lines) ** 0.6
    return lines, fibers, knot_dark


def colorize(t, dark, light):
    t = np.clip(t, 0, 1)[..., None]
    return dark[None, None, :] * (1 - t) + light[None, None, :] * t


def scratches(img, rng, count, length, along_y, lighten):
    h, w, _ = img.shape
    for _ in range(count):
        y = rng.uniform(0, h)
        x = rng.uniform(0, w)
        ang = (np.pi / 2 if along_y else 0) + rng.normal(0, 0.35)
        ln = rng.uniform(length * 0.4, length)
        for s in np.linspace(0, ln, int(ln * 2)):
            px = int(x + np.cos(ang) * s) % w
            py = int(y + np.sin(ang) * s) % h
            img[py, px] = np.clip(img[py, px] * (1 + lighten), 0, 255)


def pores(img, rng, count, along_y):
    """Поры: короткие тёмные чёрточки вдоль волокна - без них дерево как пластик."""
    h, w, _ = img.shape
    for _ in range(count):
        y = int(rng.uniform(0, h))
        x = int(rng.uniform(0, w))
        ln = int(rng.uniform(3, 9))
        k = rng.uniform(0.72, 0.9)
        for s in range(ln):
            py = (y + s) % h if along_y else y
            px = x if along_y else (x + s) % w
            img[py, px] *= k


def wall():
    """Задняя стенка шкафа: вертикальные доски тёмного ореха, 512×512, бесшовная."""
    rng = np.random.default_rng(29112026)
    h = w = 512
    boards = 4
    bw = w // boards
    lines, fibers, knot = grain(h, w, True, rng, rings=21, warp_amp=110,
                                knots=[(140, 300, 9), (410, 77, 7)])
    wear = fbm(h, w, 4, 4, 3, rng)
    xx = np.arange(w)
    board = (xx // bw).astype(int)
    shade = rng.normal(0, 0.08, boards)[board][None, :]
    t = 0.42 + 0.09 * lines + 0.34 * (fibers - 0.5) + shade - 0.30 * knot - 0.22 * (wear - 0.5)
    img = colorize(t, np.array([26, 15, 8], float), np.array([92, 58, 34], float))
    # Тёплые и холодные пятна - доски не из одного куска.
    tint = (fbm(h, w, 2, 2, 2, rng) - 0.5)[..., None] * np.array([16, 6, -6])[None, None, :]
    img = np.clip(img + tint, 0, 255)
    # Стыки досок: тёмная щель и блик кромки.
    for b in range(boards):
        x = b * bw
        img[:, x % w] *= 0.35
        img[:, (x + 1) % w] *= 0.6
        img[:, (x - 1) % w] = np.clip(img[:, (x - 1) % w] * 1.25, 0, 255)
    scratches(img, rng, 6, 60, True, 0.12)
    pores(img, rng, 2600, True)
    return Image.fromarray(np.clip(img, 0, 255).astype(np.uint8))


def plank():
    """Доска полки: горизонтальное волокно, светлее и теплее, 1024×160, бесшовная по горизонтали."""
    rng = np.random.default_rng(1129)
    h, w = 160, 1024
    lines, fibers, knot = grain(h, w, False, rng, rings=6, warp_amp=40,
                                knots=[(70, 260, 8), (110, 760, 6)])
    wear = fbm(h, w, 2, 8, 3, rng)
    t = 0.50 + 0.10 * lines + 0.32 * (fibers - 0.5) - 0.32 * knot - 0.20 * (wear - 0.5)
    img = colorize(t, np.array([70, 40, 20], float), np.array([196, 140, 88], float))
    tint = (fbm(h, w, 2, 4, 2, rng) - 0.5)[..., None] * np.array([18, 8, -4])[None, None, :]
    img = np.clip(img + tint, 0, 255)
    scratches(img, rng, 9, 110, False, 0.10)
    pores(img, rng, 2200, False)
    # Вмятины - тёмные точки потёртостей.
    for _ in range(40):
        y = int(rng.uniform(0, h))
        x = int(rng.uniform(0, w))
        r = rng.uniform(1, 3)
        yy, xx = np.ogrid[-4:5, -4:5]
        m = np.exp(-(yy * yy + xx * xx) / (r * r)) * 0.25
        ys = (np.arange(y - 4, y + 5)) % h
        xs = (np.arange(x - 4, x + 5)) % w
        img[np.ix_(ys, xs)] *= (1 - m)[..., None]
    return Image.fromarray(np.clip(img, 0, 255).astype(np.uint8))


if __name__ == '__main__':
    os.makedirs(OUT, exist_ok=True)
    wall().save(os.path.join(OUT, 'wood_wall.webp'), 'WEBP', quality=86, method=6)
    plank().save(os.path.join(OUT, 'wood_plank.webp'), 'WEBP', quality=86, method=6)
    for n in ('wood_wall.webp', 'wood_plank.webp'):
        print(n, os.path.getsize(os.path.join(OUT, n)))
