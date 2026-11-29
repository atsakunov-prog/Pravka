"""
Картинки вещей для деревянных полок (29.11.2026): владелец делает их в
другом ИИ на белом фоне, здесь фон вырезается, края чистятся от белой
каймы, картинка обрезается по вещи и ложится в drawable-nodpi под именем
decor_<вещь>_<n>.webp - приложение подхватывает её само (ShelfDecor.kt).

Запуск (numpy, scipy, Pillow - есть в conda whisperx):
    python tools/decor_sprites.py <список.txt>
Список - строки «путь_к_картинке  имя  [поворот_в_градусах]», например
    C:\\...\\bonsai.jpg  plant_1
    C:\\...\\camera.jpg  camera_1  3.7
"""
import os
import sys

import numpy as np
from PIL import Image
from scipy import ndimage

OUT = os.path.join(os.path.dirname(__file__), '..', 'slushalka', 'src', 'main', 'res', 'drawable-nodpi')
HEIGHT = 480


def cut(src, rotate=0.0):
    img = Image.open(src).convert('RGB')
    # По краю картинки бывает серая рамка в пиксель - она не фон и тянула бы обрезку.
    img = img.crop((4, 4, img.width - 4, img.height - 4))
    if rotate:
        img = img.rotate(rotate, resample=Image.BICUBIC, expand=True, fillcolor=(255, 255, 255))
    a = np.asarray(img).astype(np.float32)
    mn = a.min(axis=2)
    mx = a.max(axis=2)
    # Фон - очень белое и ровное (без фактуры), связанное с краем картинки.
    # Ровность важна: белая краска маяка тоже светлая, но шершавая, и без этой
    # проверки заливка фона откусывала стену (29.11.2026).
    m1 = ndimage.uniform_filter(mn, 5)
    m2 = ndimage.uniform_filter(mn * mn, 5)
    rough = np.sqrt(np.clip(m2 - m1 * m1, 0, None))
    white = (mn >= 249) & (mx - mn <= 12) & (rough <= 3.2)
    lab, n = ndimage.label(white)
    border = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))) - {0}
    bg = np.isin(lab, list(border))
    # Просветы внутри вещи (между листьями, в ручке, под тачкой) - тот же
    # ровный белый, что фон: светлый и без фактуры. Белая краска маяка и
    # фарфор так не выглядят - у них тени и трещинки, их не трогаем.
    if n:
        idx = np.arange(1, n + 1)
        size = ndimage.sum(white, lab, idx)
        mean = ndimage.mean(mn, lab, idx)
        std = ndimage.standard_deviation(mn, lab, idx)
        hole = (size >= 12) & (mean >= 250) & (std <= 3.5)
        holes = np.isin(lab, idx[hole])
        bg = bg | holes
    # Светлая кайма, которой ИИ обводит вещь, - съесть фоном на 3 пикселя внутрь.
    halo = (mn >= 195) & ((mx - mn) <= 34)
    for _ in range(3):
        bg = bg | (ndimage.binary_dilation(bg) & halo)
    # Мягкий край: полоса в 3 пикселя у фона, прозрачность - по тому, насколько
    # пиксель отличается от белого; потом лёгкое размытие только в полосе.
    alpha = np.where(bg, 0.0, 1.0)
    band = ndimage.binary_dilation(bg, iterations=3) & ~bg
    # Светлое бесцветное у края - это кайма фона (её оставляет ИИ), а не вещь:
    # оно уходит в прозрачность раньше цветного.
    grey = (mx - mn) <= 24
    soft = np.where(grey, np.clip((240.0 - mn) / 46.0, 0.0, 1.0), np.clip((252.0 - mn) / 38.0, 0.0, 1.0))
    alpha = np.where(band, soft, alpha)
    # Внешний ободок снять: минимум по соседям в полосе.
    eroded = ndimage.grey_erosion(alpha, size=(3, 3))
    alpha = np.where(band, np.minimum(alpha, eroded * 0.5 + alpha * 0.5), alpha)
    blurred = ndimage.gaussian_filter(alpha, 1.0)
    zone = ndimage.binary_dilation(bg, iterations=4)
    alpha = np.where(zone, blurred, alpha)
    deep = bg & ~ndimage.binary_dilation(~bg, iterations=2)
    alpha[deep] = 0
    # Ещё на пиксель внутрь и мягко: светлый пунктир по контуру (зашит в
    # картинку генератором) уходит под край.
    shrunk = ndimage.gaussian_filter(ndimage.grey_erosion(alpha, size=(3, 3)), 0.8)
    alpha = np.where(zone, np.minimum(alpha, shrunk), alpha)
    # Сор вокруг вещи (пятна шума JPEG на фоне) - убрать: остаются только
    # крупные куски, сама вещь и то, что рядом с ней (ягоды на ветках).
    solid = alpha > 0.5
    lab2, n2 = ndimage.label(solid)
    if n2 > 1:
        sizes = ndimage.sum(solid, lab2, range(1, n2 + 1))
        keep = np.zeros(n2 + 1, bool)
        keep[1:] = sizes >= max(sizes.max() * 0.004, 30)
        mask = ndimage.binary_dilation(keep[lab2], iterations=4)
        alpha = np.where(mask, alpha, 0.0)
    # Край без белого свечения (владелец: «края чуть светятся белым из-за
    # фона»). Полупрозрачные пиксели края берут цвет у ближайшего плотного
    # пикселя самой вещи, а не у белого фона; прозрачные - тоже (иначе при
    # уменьшении белый из-под прозрачного подмешивался бы в край).
    k = np.clip(alpha, 1e-3, 1.0)[..., None]
    unpre = np.clip((a - 255.0 * (1 - k)) / k, 0, 255)
    opaque = alpha >= 0.9
    if opaque.any():
        _, (iy, ix) = ndimage.distance_transform_edt(~opaque, return_indices=True)
        inner = a[iy, ix]
        own = np.clip((alpha - 0.45) / 0.45, 0.0, 1.0)[..., None]
        rgb = np.where(opaque[..., None], a, unpre * own + inner * (1 - own))
    else:
        rgb = unpre
    rgba = np.dstack([rgb, alpha * 255]).astype(np.uint8)
    out = Image.fromarray(rgba, 'RGBA')
    box = out.getchannel('A').point(lambda v: 255 if v > 60 else 0).getbbox()
    if box:
        m = 3
        box = (max(0, box[0] - m), max(0, box[1] - m), min(out.width, box[2] + m), min(out.height, box[3] + m))
        out = out.crop(box)
    if out.height > HEIGHT:
        # Уменьшение - с учётом прозрачности (RGBa): цвет прозрачных пикселей
        # не попадает в край.
        out = out.convert('RGBa').resize((round(out.width * HEIGHT / out.height), HEIGHT), Image.LANCZOS).convert('RGBA')
    return out


def main(listing):
    os.makedirs(OUT, exist_ok=True)
    for line in open(listing, encoding='utf-8'):
        parts = line.split()
        if len(parts) < 2 or line.lstrip().startswith('#'):
            continue
        src, name = parts[0], parts[1]
        rot = float(parts[2]) if len(parts) > 2 else 0.0
        img = cut(src, rot)
        path = os.path.join(OUT, f'decor_{name}.webp')
        img.save(path, 'WEBP', quality=88, method=6)
        print(name, img.size, os.path.getsize(path))


if __name__ == '__main__':
    main(sys.argv[1])
