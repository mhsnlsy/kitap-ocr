"""Kıvrık sayfa, çift sayfa ve parmaklı fotoğraf üretir (referans metinle).
Sayfa, cilde doğru çöken bir silindir yüzey olarak iğne deliği kamerayla görüntülenir; ardından kamera eğimi, gölge, gürültü eklenir."""
import sys, numpy as np, cv2
from PIL import Image, ImageDraw, ImageFont
OUT = sys.argv[1]; rng = np.random.default_rng(5)
F = ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf', 34)
P = ["Mondros Mütarekesi'nin ardından İstanbul'un işgali, şehrin gündelik yaşamını köklü biçimde değiştirdi. Boğaz'ın iki yakasında kurulan karakollar, Galata ve Kadıköy iskeleleri çevresinde sıkı bir denetim uyguluyor, limana giren her geminin yükü ayrıntılı olarak kayda geçiriliyordu.",
 "Ankara'ya ulaşan haberler çoğu zaman eksik ve gecikmeliydi. Çarşıdaki esnaf, liman işçileri ve vapur çalışanları, ellerindeki küçük ayrıntıları birleştirerek işgal kuvvetlerinin hareketlerini izliyordu. Şifreli mektuplar ekmek sepetlerinin dibinde, tütün paketlerinin arasında gönderilirdi.",
 "Çanakkale Boğazı'ndaki savunma hattı, 1915 yılının ilkbaharında büyük bir sınavdan geçti. Gelibolu Yarımadası'nın sarp kıyılarında günlerce süren çatışmalar, her iki taraf için de ağır kayıplarla sonuçlandı. Bu isimler mücadelenin hafızalarda kalan sembolleri hâline geldi.",
 "Osmanlı maliyesinin on dokuzuncu yüzyıldaki durumu, yalnızca gelir ve gider kalemleriyle açıklanamayacak kadar karmaşıktı. Tuz, tütün, damga pulu ve balıkçılık resimleri gibi kalemler doğrudan bu idareye devredilmişti. Yine de bu dönemde demiryolu yatırımları sürdürüldü.",
 "Haydarpaşa'dan Bağdat'a uzanan hat, hem iktisadi hem de siyasi açıdan dönemin en tartışmalı projelerinden biri olarak anılır. Şirketlerin imtiyaz sözleşmeleri, yerel esnafın şikâyetleri ve nüfus hareketleri arşiv belgelerinde ayrıntılı biçimde görülür."]
W, H = 1150, 1700
PAPER = (238, 232, 218)
def page(ix, cols=1):
    im = Image.new('RGB', (W, H), PAPER); d = ImageDraw.Draw(im); y = 140; txt = []; gap = 60
    cwid = (W - 260 - gap * (cols - 1)) // cols; col = 0
    for k in ix:
        line = []; first = True; txt.append(P[k])
        for w in P[k].split() + [None]:
            x0 = 130 + col * (cwid + gap); st = x0 + (50 if first else 0)
            if w is not None and st + d.textlength(' '.join(line + [w]), font=F) <= x0 + cwid: line.append(w); continue
            tw = sum(d.textlength(a, font=F) for a in line); sp = d.textlength(' ', font=F) if w is None or len(line) < 2 else (x0 + cwid - st - tw) / (len(line) - 1); x = st
            for a in line: d.text((x, y), a, font=F, fill=(35, 32, 30)); x += d.textlength(a, font=F) + sp
            y += 52; first = False; line = [w]
            if y > H - 180 and col < cols - 1: col += 1; y = 140
    return np.asarray(im), '\n\n'.join(txt)
def table(kind, h, w):
    base = {'kumas': (128, 32, 38), 'ahsap': (176, 124, 82), 'beyaz': (232, 230, 226), 'koyu': (52, 50, 54)}[kind]
    n = rng.normal(0, 14, (h // 3 + 1, w // 3 + 1, 1)) if kind != 'ahsap' else np.repeat(cv2.GaussianBlur(rng.normal(0, 60, (h // 3 + 1, 1)), (0, 0), 3).reshape(-1, 1, 1), w // 3 + 1, 1) + rng.normal(0, 3, (h // 3 + 1, w // 3 + 1, 1))
    b = cv2.resize(np.clip(np.array(base) + n * (np.array(base) / max(base)) * (.35 if kind == 'beyaz' else 1), 0, 255).astype(np.uint8), (w, h)); return cv2.GaussianBlur(b, (0, 0), 1.2)
def shoot(name, pages, spine, depth, txt, tab='kumas', tilt=.05, rot=0.0, fingers=(), size=None):
    """spine: cildin düz tuvaldeki x'i (0 ya da W·n), depth: ciltteki çökme (px; 1150 px ≈ 14 cm)."""
    flat = np.concatenate(pages, 1); fh, fw = flat.shape[:2]; L = 190.; Hc = 2500.
    u = np.linspace(-fw - 400, fw + 400, 20001); zf = depth * np.exp(-np.abs(u) / L); dz = np.abs(np.gradient(zf, u)); dx = np.sqrt(np.clip(1 - dz ** 2, .04, 1))
    X = np.cumsum(dx) * (u[1] - u[0]); X -= np.interp(0, u, X)
    e0, e1 = np.interp([-spine, fw - spine], u, X); cx = (e0 + e1) / 2; px = Hc * (X - cx) / (Hc + zf)            # izdüşüm
    cw, ch = size or (int(e1 - e0) + 330, fh + 300)
    A = cv2.getRotationMatrix2D((cw / 2, ch / 2), rot, 1); A = np.vstack([A, [0, 0, 1]]); q = tilt * cw / 2
    Pm = cv2.getPerspectiveTransform(np.float32([[q, 0], [cw - q, 0], [cw, ch], [0, ch]]), np.float32([[0, 0], [cw, 0], [cw, ch], [0, ch]]))
    M = Pm @ A; gx, gy = np.meshgrid(np.arange(cw, dtype=np.float64), np.arange(ch, dtype=np.float64)); w_ = M[2, 0] * gx + M[2, 1] * gy + M[2, 2]
    qx = (M[0, 0] * gx + M[0, 1] * gy + M[0, 2]) / w_ - cw / 2; qy = (M[1, 0] * gx + M[1, 1] * gy + M[1, 2]) / w_ - ch / 2
    U = np.interp(qx, px, u); z = depth * np.exp(-np.abs(U) / L); V = qy * (Hc + z) / Hc + fh / 2
    mx, my = (U + spine).astype(np.float32), V.astype(np.float32)
    m = cv2.remap(np.full((fh, fw), 255, np.uint8), mx, my, cv2.INTER_LINEAR, borderValue=0)
    im = cv2.remap(flat, mx, my, cv2.INTER_AREA, borderMode=cv2.BORDER_REPLICATE).astype(np.float32)
    if depth: im *= (1 - .5 * np.exp(-np.abs(U) / 85))[..., None]
    im *= np.linspace(.90, 1.02, cw)[None, :, None]; a = (cv2.GaussianBlur(m, (0, 0), 1) / 255.)[..., None]; im = im * a + table(tab, ch, cw) * (1 - a)
    for (fx, fy, ang, ln, th) in fingers:
        k = np.zeros((ch, cw), np.uint8); p0 = np.array([fx * cw, fy * ch]); dd = np.array([np.cos(ang), np.sin(ang)]); cv2.line(k, tuple(int(v) for v in p0), tuple(int(v) for v in p0 + dd * ln), 255, th, cv2.LINE_AA)
        sh = cv2.GaussianBlur(k, (0, 0), 14)[..., None] / 255.; im = im * (1 - .30 * sh); k = cv2.GaussianBlur(k, (0, 0), 2)[..., None] / 255.; s = np.array([206, 150, 128.]) * (1 + rng.normal(0, .02, (ch, cw, 1))); im = im * (1 - k) + s * k
        nail = np.zeros((ch, cw), np.uint8); cv2.ellipse(nail, tuple(int(v) for v in p0 + dd * 18), (int(th * .42), int(th * .3)), np.degrees(ang), 0, 360, 255, -1, cv2.LINE_AA); nail = nail[..., None] / 255. * .6; im = im * (1 - nail) + np.array([226, 178, 164.]) * nail
    im = cv2.GaussianBlur(im, (0, 0), .8) + rng.normal(0, 3.5, im.shape)
    cv2.imwrite(f'{OUT}/{name}.jpg', np.clip(im, 0, 255).astype(np.uint8)[..., ::-1], [1, 92]); open(f'{OUT}/{name}.txt', 'w').write(txt)
A_, ta = page([0, 1, 4]); B_, tb = page([2, 3, 0]); C_, tc = page([0, 1, 2, 3, 4], 2); S_, ts = page([3]); two = ta + '\n=====\n' + tb
shoot('duz', [A_], 0, 0, ta, tilt=0); shoot('kivrik1', [A_], W, 170, ta, 'ahsap'); shoot('kivrik2', [B_], 0, 170, tb, 'koyu', tilt=.09, rot=1.5)
shoot('kivrik3', [A_], W, 110, ta, 'beyaz', tilt=.03, rot=-2)
shoot('parmak1', [B_], 0, 90, tb, 'kumas', fingers=[(.845, .55, .15, 400, 115), (.35, .895, 1.5, 300, 110)]); shoot('parmak2', [A_], W, 0, ta, 'ahsap', fingers=[(.11, .62, np.pi * .96, 300, 118)])
shoot('parmakyazi', [B_], 0, 0, tb, 'ahsap', fingers=[(.72, .42, .1, 700, 120)])
shoot('cift1', [A_, B_], W, 150, two, 'ahsap', fingers=[(.085, .74, np.pi * .97, 300, 118), (.915, .7, .1, 300, 120)]); shoot('cift2', [A_, B_], W, 90, two, 'beyaz', tilt=.03, rot=1.2)
shoot('cift3', [A_, S_], W, 150, ta + '\n=====\n' + ts, 'koyu'); shoot('ciftduz', [A_, B_], W, 0, two, 'kumas')
shoot('sutun', [C_], 0, 60, tc, 'ahsap'); shoot('sutunyatay', [C_], 0, 0, tc, 'beyaz', size=(2700, 1900))
shoot('cift4', [A_, B_], W, 120, two, 'beyaz', size=(2700, 3300)); shoot('cift5', [B_, S_], W, 60, tb + '\n=====\n' + ts, 'ahsap', rot=-1.5, size=(2700, 3300))
