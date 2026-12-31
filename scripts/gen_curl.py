"""Köşesi kalkan (yukarıda iki ucu ayrı ayrı bükülen) sayfa ve objektife yakın, bulanık parmağın yazıya vuran sıcak ışığı.
Kullanım: python3 scripts/gen_curl.py KLASÖR  (gen_spread.py'nin metinleri ve yazı tipi)"""
import sys, re, os, numpy as np, cv2
from PIL import Image, ImageDraw, ImageFont
OUT = sys.argv[1]; os.makedirs(OUT, exist_ok=True); rng = np.random.default_rng(3)
src = open(os.path.join(os.path.dirname(__file__), 'gen_spread.py'), encoding='utf8').read()
P = eval(re.search(r'^P = (\[.*?\])\nW, H', src, re.S | re.M).group(1))
P.append("Kapıyı kısık bir sesle çaldı; kırık camın önünde bekliyor, eski defterleri masaya bırakıyordum. İkinci katta oturan yaşlı kadın ışığı yaktı, yavrum diye seslendi. Var gücümle yukarı çıktım ve kapının ardında ıslak bir şemsiye buldum. İnsan bazen aradığını en karanlık köşede buluyor.")
W, H = 1400, 2100; F = ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf', 34)
def page(ix):
    im = Image.new('RGB', (W, H), (205, 198, 190)); d = ImageDraw.Draw(im); y = 230; L, R = 130, W - 130; txt = []
    for k in ix:
        line = []; first = True; txt.append(P[k])
        for w in P[k].split() + [None]:
            st = L + (50 if first else 0)
            if w is not None and st + d.textlength(' '.join(line + [w]), font=F) <= R: line.append(w); continue
            tw = sum(d.textlength(a, font=F) for a in line); sp = d.textlength(' ', font=F) if w is None or len(line) < 2 else (R - st - tw) / (len(line) - 1); x = st
            for a in line: d.text((x, y), a, font=F, fill=(45, 42, 42)); x += d.textlength(a, font=F) + sp
            y += 54; first = False; line = [w]
    return np.asarray(im).astype(np.float32), '\n\n'.join(txt)
def shoot(name, ix, left, right, glow, blur, reach=130):
    im, t = page(ix); gx, gy = np.meshgrid(np.arange(W, dtype=np.float32), np.arange(H, dtype=np.float32))
    # yukarı köşeler: solda yukarı, sağda aşağı bükülme; aşağıya doğru söner
    fade = np.exp(-np.clip(gy - 150, 0, None) / 260)
    dy = fade * (-left * np.exp(-gx / 170) + right * np.exp(-(W - gx) / 110)) + 10 * np.sin(gx / W * np.pi)
    im = cv2.remap(im, gx, (gy - dy).astype(np.float32), cv2.INTER_CUBIC, borderMode=cv2.BORDER_REPLICATE)
    if blur: b = cv2.GaussianBlur(im, (0, 0), blur); a = np.exp(-np.clip(gy - 200, 0, None) / 250)[..., None]; im = im * (1 - a) + b * a
    im *= np.linspace(1.02, .86, W)[None, :, None]
    if glow:
        fx, fy = -25, H * .47; r = np.hypot((gx - fx) / 1.0, (gy - fy) / 1.5)
        a = np.exp(-(np.clip(r - 40, 0, None) / reach) ** 2)[..., None] * glow   # yarı saydam sıcak ışık
        im = im * (1 - a) + im * np.array([1.08, .90, .84]) * a
        s = (1 / (1 + np.exp(np.clip((r - 75) / 9, -50, 50))))[..., None]; im = im * (1 - s) + np.array([214, 140, 92.]) * s   # parmağın kendisi
    im = im + rng.normal(0, 4, im.shape)
    cv2.imwrite(f'{OUT}/{name}.jpg', np.clip(im, 0, 255).astype(np.uint8)[..., ::-1], [1, 90]); open(f'{OUT}/{name}.txt', 'w').write(t)
shoot('duz', [5, 0, 1, 4, 2], 0, 0, 0, 0)
shoot('kose1', [5, 0, 1, 4, 2], 45, 25, 0, 0); shoot('kose2', [1, 5, 3, 0, 4], 110, 90, 0, 1.6); shoot('kose3', [2, 0, 5, 3, 1], 80, 130, 0, 1.2)
shoot('isik1', [5, 0, 1, 4, 2], 0, 0, .8, 0); shoot('isik2', [3, 1, 5, 2, 0], 0, 0, 1.0, 0, 260); shoot('isik3', [0, 1, 5, 3, 2], 0, 0, 1.4, 0, 200)
shoot('hepsi', [5, 2, 0, 1, 3], 110, 100, 1.2, 1.4, 230)
