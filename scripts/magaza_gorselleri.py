"""App Store görselleri: python3 scripts/magaza_gorselleri.py EKRANLAR LITERATA_BOLD.ttf  (EKRANLAR: ios/magaza-gorselleri.sh çıktısı)"""
import os, sys
from PIL import Image, ImageDraw, ImageFont
TEXT = {'tr': ['Sayfayı göster,\nmetni okusun', 'Okuduğu her\nsözcüğü gör', 'Kâğıt kitaptan\nEPUB ve PDF', 'Kıvrık sayfayı\nkendisi düzeltir'],
        'en': ['Show a page,\nit reads the text', 'See every word\nit has read', 'From paper\nto EPUB and PDF', 'Straightens\ncurved pages']}
BACK = [('#17181C', '#E8C98F'), ('#C9D6C3', '#1D2B20'), ('#E9DFCB', '#221C12'), ('#7A3B2E', '#F8E9DC')]
SIZE = {'telefon': (1320, 2868), 'tablet': (2064, 2752)}
def rounded(im, r):
    m = Image.new('L', (im.width * 2, im.height * 2)); ImageDraw.Draw(m).rounded_rectangle((0, 0, m.width - 1, m.height - 1), r * 2, fill=255)
    return m.resize(im.size, Image.LANCZOS)
def picture(shot, text, colors, W, H, path):
    im = Image.new('RGB', (W, H), colors[0]); d = ImageDraw.Draw(im); size = W // 11; f = ImageFont.truetype(path, size)
    while max(d.textlength(l, font=f) for l in text.split('\n')) > W * .86: size -= 2; f = ImageFont.truetype(path, size)
    d.multiline_text((W / 2, H * .05), text, font=f, fill=colors[1], anchor='ma', align='center', spacing=size * .28)
    top = int(H * .05 + size * 3.3); s = Image.open(shot).convert('RGB'); w = min(int(W * .8), int((H * .97 - top) * s.width / s.height))
    s = s.resize((w, round(s.height * w / s.width)), Image.LANCZOS); e = W // 90; x = (W - w) // 2; r = W // 15 if H / W > 1.6 else W // 40
    fr = Image.new('RGB', (w + 2 * e, s.height + 2 * e), '#3A3B40' if colors[0] == '#17181C' else '#0C0C0E'); im.paste(fr, (x - e, top - e), rounded(fr, r + e)); im.paste(s, (x, top), rounded(s, r)); return im
if __name__ == '__main__':
    root = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'magaza', 'gorseller')
    for kind, (W, H) in SIZE.items():
        for lang, t in TEXT.items():
            for i, x in enumerate(t):
                p = os.path.join(sys.argv[1], f'{kind}-{lang}-{i + 1}.jpg')
                if not os.path.exists(p): print('yok', p); continue
                o = os.path.join(root, lang, kind); os.makedirs(o, exist_ok=True); picture(p, x, BACK[i], W, H, sys.argv[2]).save(os.path.join(o, f'{i + 1}.jpg'), quality=90, subsampling=0)
