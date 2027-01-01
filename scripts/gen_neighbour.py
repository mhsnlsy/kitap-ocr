"""Yandaki sayfası kadraja taşmış fotoğraflar: gen_spread.py çıktısındaki çift sayfalardan kırpılır.
komsu_*: taşan sayfa atılmalı; yok_*: hiçbir şey atılmamalı. Kullanım: gen_neighbour.py SPREAD ÇIKTI"""
import sys, cv2, numpy as np
S, O = sys.argv[1:3]
def put(n, im, t): cv2.imwrite(f'{O}/{n}.jpg', im, [1, 92]); open(f'{O}/{n}.txt', 'w').write(t)
def turn(im, a): h, w = im.shape[:2]; return cv2.warpAffine(im, cv2.getRotationMatrix2D((w / 2, h / 2), a, 1), (w, h), borderMode=cv2.BORDER_REPLICATE)
for n in ['cift1', 'cift2', 'cift3', 'cift4', 'cift5', 'ciftduz']:
    im = cv2.imread(f'{S}/{n}.jpg'); l, r = open(f'{S}/{n}.txt').read().split('\n=====\n'); w = im.shape[1]; m = w // 2
    for f in (.10, .14, .20, .27):
        for a in (0, 2.5, -2.5):
            if a and f != .14: continue
            put(f'komsu_{n}_sol{int(f*100)}_{a}', turn(im[:, m - int(w * f):], a), r); put(f'komsu_{n}_sag{int(f*100)}_{a}', turn(im[:, :m + int(w * f)], a), l)
for n in ['duz', 'kivrik1', 'kivrik2', 'kivrik3', 'parmak2', 'sutun']:
    im = cv2.imread(f'{S}/{n}.jpg'); t = open(f'{S}/{n}.txt').read(); h, w = im.shape[:2]; put(f'yok_{n}', im, t)
    for k, x in enumerate((.17, .22, .30)): put(f'yok_{n}_kesik{k}', im[:, int(w * x):], ''); put(f'yok_{n}_kesiksag{k}', im[:, :int(w * (1 - x))], '')
# kenar notu, madde numarası, dar sütunlu tablo; kenara yakın kadrajla
from PIL import Image, ImageDraw, ImageFont
F = ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf', 34); K = ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf', 24)
W = open(f'{S}/duz.txt').read().split()
def lines(d, x, y, w, n, f, step, k=0):
    for _ in range(n):
        s = ''
        while d.textlength(s + W[k % len(W)], font=f) < w: s += W[k % len(W)] + ' '; k += 1
        d.text((x, y), s, font=f, fill=(35, 32, 30)); y += step
    return y
for near in (18, 45, 90):
    for kind in ('not', 'madde', 'tablo', 'satirno'):
        im = Image.new('RGB', (1250, 1700), (238, 232, 218)); d = ImageDraw.Draw(im); x = {'not': 260, 'madde': 110, 'tablo': 300, 'satirno': 100}[kind] + near; lines(d, x, 120, 1180 - x, 28, F, 52)
        for i in range(28):
            y = 120 + 52 * i
            if kind == 'madde' and i % 2 == 0: d.text((near, y), f'{i // 2 + 1}.', font=F, fill=(35, 32, 30))
            if kind == 'satirno' and i % 5 == 4: d.text((near, y), str(i + 1), font=K, fill=(35, 32, 30))
            if kind == 'tablo': d.text((near, y), W[i * 3][:9], font=F, fill=(35, 32, 30))
        if kind == 'not': [lines(d, near, 200 + 420 * q, 200, 5, K, 32, 40 * q) for q in range(3)]
        put(f'yok_{kind}_{near}', cv2.cvtColor(np.asarray(im), cv2.COLOR_RGB2BGR), '')
