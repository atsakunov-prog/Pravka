"""
Люстра для полок (30.11.2026): картинка владельца на чёрном фоне (JPEG -
прозрачности нет) - фон вырезается здесь и ложится в drawable-nodpi как
lamp_candles.webp (приложение берёт её вместо lamp_chandelier само).

Чёрный фон вырезается проще белого: цвет края - это вещь, умноженная на
свою непрозрачность (фон чёрный, в цвет он ничего не добавляет), поэтому
делим на неё. Фон - чёрное, связанное с краем картинки: просветы между
рожками и тёмное внутри хрусталя уходят в прозрачность, блики остаются.

Запуск (numpy, scipy, Pillow - есть в conda whisperx):
    python tools/lamp_sprite.py <картинка> [имя=lamp_candles]
"""
import os
import sys

import numpy as np
from PIL import Image
from scipy import ndimage

OUT = os.path.join(os.path.dirname(__file__), '..', 'slushalka', 'src', 'main', 'res', 'drawable-nodpi')
WIDTH = 960


def cut_black(src):
    a = np.asarray(Image.open(src).convert('RGB')).astype(np.float32)
    mx = a.max(axis=2)
    # Фон - почти чёрное, связанное с краем, и замкнутые чёрные просветы
    # между рожками (они не касаются края, но тоже фон): всё чёрное крупнее
    # крапинки. Мелкие чёрные точки на латуни - тени, их не трогаем.
    dark = mx <= 10
    lab, n = ndimage.label(dark)
    border = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))) - {0}
    sizes = ndimage.sum(dark, lab, range(1, n + 1)) if n else np.zeros(0)
    keep = np.zeros(n + 1, bool)
    keep[1:] = sizes >= 60
    for b in border:
        keep[b] = True
    bg = keep[lab]
    # Непрозрачность по яркости у края фона: тусклое у края - полупрозрачное
    # (край латуни); внутри вещи - плотное.
    soft = np.clip((mx - 6.0) / 24.0, 0.0, 1.0)
    near = ndimage.binary_dilation(bg, iterations=3)
    alpha = np.where(bg, 0.0, np.where(near, soft, 1.0))
    # Ореол пламени - не вещь, а свет: вокруг огней тусклое уходит в
    # полупрозрачное тёплое (иначе на стене вокруг свечи тёмный кружок).
    r, b = a[..., 0], a[..., 2]
    flame = (mx >= 235) & (r - b >= 40)
    if flame.any():
        dist = ndimage.distance_transform_edt(~flame)
        glow = dist <= 70
        alpha = np.where(glow, np.minimum(alpha, np.clip((mx - 6.0) / 90.0, 0.0, 1.0)), alpha)
    alpha = ndimage.gaussian_filter(alpha, 0.6)
    alpha[bg & ~ndimage.binary_dilation(~bg, iterations=1)] = 0.0
    # Цвет без чёрного: вещь = наблюдаемое / непрозрачность (фон чёрный).
    k = np.clip(alpha, 1e-3, 1.0)[..., None]
    rgb = np.clip(a / k, 0, 255)
    opaque = alpha >= 0.9
    if opaque.any():
        _, (iy, ix) = ndimage.distance_transform_edt(~opaque, return_indices=True)
        inner = a[iy, ix]
        own = np.clip((alpha - 0.25) / 0.65, 0.0, 1.0)[..., None]
        rgb = np.where(opaque[..., None], a, rgb * own + inner * (1 - own))
    out = Image.fromarray(np.dstack([rgb, alpha * 255]).clip(0, 255).astype(np.uint8), 'RGBA')
    box = out.getchannel('A').point(lambda v: 255 if v > 40 else 0).getbbox()
    if box:
        m = 6
        # Сверху - без поля: цепь уходит в край, к ней пристраивается цепь из кода.
        box = (max(0, box[0] - m), 0, min(out.width, box[2] + m), min(out.height, box[3] + m))
        out = out.crop(box)
    if out.width > WIDTH:
        out = out.convert('RGBa').resize((WIDTH, round(out.height * WIDTH / out.width)), Image.LANCZOS).convert('RGBA')
    return out


if __name__ == '__main__':
    name = sys.argv[2] if len(sys.argv) > 2 else 'lamp_candles'
    img = cut_black(sys.argv[1])
    path = os.path.join(OUT, name + '.webp')
    img.save(path, 'WEBP', quality=90, method=6, alpha_quality=90)
    print(name, img.size, os.path.getsize(path))
