# Sentetik Türkçe test seti: sayfa görselleri + referans metinler (bilinen doğru metin)
import random, math, os, textwrap
from PIL import Image, ImageDraw, ImageFont, ImageFilter, ImageEnhance
import numpy as np
random.seed(7); np.random.seed(7)
OUT = "/work/testset"
F = "/usr/share/fonts/truetype/dejavu/"
def font(name, size): return ImageFont.truetype(F + name, size)
SERIF, SERIFB, SANS, SANSB = "DejaVuSerif.ttf", "DejaVuSerif-Bold.ttf", "DejaVuSans.ttf", "DejaVuSans-Bold.ttf"
W, H = 1600, 2260

P1 = ("Mondros Mütarekesi'nin ardından İstanbul'un işgali, şehrin gündelik yaşamını köklü biçimde değiştirdi. "
      "Boğaz'ın iki yakasında kurulan karakollar, Galata ve Kadıköy iskeleleri çevresinde sıkı bir denetim uyguluyor, "
      "limana giren her geminin yükü ayrıntılı olarak kayda geçiriliyordu. Şişli'deki depolardan Üsküdar'a, oradan da "
      "Anadolu'nun iç bölgelerine uzanan gizli yollar, cephane taşıyan küçük kafilelerin güvenli geçişi için yeniden düzenlendi.")
P2 = ("Ankara'ya ulaşan haberler çoğu zaman eksik ve gecikmeliydi. Bu yüzden Karakol Cemiyeti'nin kurduğu ağ, yalnızca silah "
      "değil, aynı zamanda bilgi taşıyordu. Çarşıdaki esnaf, liman işçileri ve vapur çalışanları, ellerindeki küçük ayrıntıları "
      "birleştirerek işgal kuvvetlerinin hareketlerini izliyordu. Şifreli mektuplar ekmek sepetlerinin dibinde, tütün "
      "paketlerinin arasında ve hatta kitap ciltlerinin içinde gönderilirdi.")
P3 = ("Çanakkale Boğazı'ndaki savunma hattı, 1915 yılının ilkbaharında büyük bir sınavdan geçti. Gelibolu Yarımadası'nın "
      "sarp kıyılarında günlerce süren çatışmalar, her iki taraf için de ağır kayıplarla sonuçlandı. Çiğdemtepe, Conkbayırı "
      "ve Anafartalar gibi isimler, bu mücadelenin hafızalarda kalan sembolleri hâline geldi.")
SMALL = ("Osmanlı maliyesinin on dokuzuncu yüzyıldaki durumu, yalnızca gelir ve gider kalemleriyle açıklanamayacak kadar karmaşıktı. "
         "Düyun-ı Umumiye İdaresi'nin 1881'de kurulması, devlet gelirlerinin önemli bir bölümünün yabancı alacaklıların denetimine "
         "geçmesi anlamına geliyordu. Tuz, tütün, damga pulu ve balıkçılık resimleri gibi kalemler doğrudan bu idareye devredilmiş; "
         "böylece Bâbıâli'nin bütçe üzerindeki hareket alanı ciddi ölçüde daralmıştı. Yine de bu dönemde demiryolu yatırımları, "
         "telgraf hatları ve liman düzenlemeleri sürdürüldü. Haydarpaşa'dan Bağdat'a uzanan hat, hem iktisadi hem de siyasi "
         "açıdan dönemin en tartışmalı projelerinden biri olarak anılır. Şirketlerin imtiyaz sözleşmeleri, yerel esnafın "
         "şikâyetleri ve nüfus hareketleri arşiv belgelerinde ayrıntılı biçimde görülür.")
COL1 = ("Sivas Kongresi, Anadolu'nun dört bir yanından gelen temsilcileri bir araya getirdi. Eylül 1919'da toplanan kongrede "
        "ulusal iradenin esas alınması, manda ve himaye tekliflerinin reddedilmesi kararlaştırıldı. Delegeler arasındaki "
        "görüş ayrılıkları uzun tartışmalara yol açtı, ancak ortak amaç her seferinde öne çıktı.")
COL2 = ("Erzurum'da alınan kararlar, Sivas'ta daha geniş bir çerçeveye kavuştu. Cemiyetlerin birleştirilmesi, "
        "Heyet-i Temsiliye'nin kurulması ve haberleşme düzeninin sağlanması, hareketin örgütsel omurgasını oluşturdu. "
        "Şehrin eski mahallelerinde misafir edilen delegeler, geceleri bile toplantı yapıyordu.")
FOOT_BODY = ("İzmir'in 15 Mayıs 1919'da işgal edilmesi, yurdun her köşesinde büyük bir tepki uyandırdı.¹ Gazeteler, "
             "belediye kayıtları ve konsolosluk raporları aynı günlerde birbirinden farklı sayılar ve ifadeler kullanıyordu.² "
             "Bu tutarsızlıklar, olayların yeniden kurulmasında araştırmacıları temkinli olmaya zorlar.")
FOOT1 = "¹ Kordon ve Konak çevresindeki olaylar için dönemin gazetelerine ve belediye zabıtlarına bakınız."
FOOT2 = "² Konsolosluk raporlarındaki ölçü birimleri ile yerel kayıtlardaki ifadeler her zaman uyuşmaz."
MIXED = ("Seyyah Évliyâ Çelebi'nin anlatımlarında şehirler, çarşılar ve hanlar canlı bir dille tasvir edilir. "
         "Fransız gezgin Théophile Gautier, Constantinople için şöyle yazmıştı: « une ville qui ne ressemble à aucune autre ». "
         "Alman seyyah Moltke ise mektuplarında Boğaz'ın güzelliğinden söz eder: „Die Aussicht ist unbeschreiblich schön.“ "
         "İngilizce kaynaklarda da benzer ifadeler görülür: \"The Bosphorus is the most beautiful strait in the world.\"")
HEAD_BODY = [("1. GİRİŞ", "Bu çalışma, İstanbul'un işgal yıllarındaki lojistik ağlarını inceler. Kaynaklar arasında şifreli telgraflar, "
              "ticaret defterleri ve hatıralar yer alır."),
             ("2. YÖNTEM", "Belgeler tarih sırasına göre taranmış, yer isimleri güncel yazımla karşılaştırılmıştır. Özellikle "
              "Şişli, Çengelköy, Üsküdar ve Kuzguncuk adları dikkatle ele alınmıştır."),
             ("3. BULGULAR", "Kafilelerin yüzde yetmişi gece vaktinde, kalan kısmı ise sabaha karşı hareket etmiştir. "
              "Rotaların çoğu Kartal ve Gebze üzerinden Anadolu'ya bağlanır.")]
TABLE = [["Yıl", "Şehir", "Nüfus", "Not"],
         ["1881", "İstanbul", "873.565", "Düyun-ı Umumiye"],
         ["1893", "İzmir", "200.000", "Liman kenti"],
         ["1905", "Selanik", "126.000", "Demiryolu bağlantısı"],
         ["1914", "Çanakkale", "35.000", "Boğaz savunması"],
         ["1919", "Sivas", "43.000", "Kongre şehri"]]

def paper(w=W, h=H, tint=(247, 242, 230)):
    base = np.zeros((h, w, 3), np.float32); base[:] = tint
    yy, xx = np.mgrid[0:h, 0:w]
    shade = 1 - 0.07 * ((xx - w / 2) ** 2 / (w / 2) ** 2 * 0.6 + (yy - h / 2) ** 2 / (h / 2) ** 2 * 0.4)
    base *= shade[..., None]
    base += np.random.normal(0, 3.0, base.shape)
    return Image.fromarray(np.clip(base, 0, 255).astype(np.uint8))

def wrap_draw(d, text, fnt, x, y, width, fill=(25, 22, 20), lead=1.45):
    avg = d.textlength("abcdefghijklmnoprstuvyz ", font=fnt) / 24
    lines = textwrap.wrap(text, width=max(10, int(width / avg)))
    # genişliği gerçek ölçüyle doğrula
    out = []
    cur = ""
    for word in text.split():
        t = (cur + " " + word).strip()
        if d.textlength(t, font=fnt) <= width: cur = t
        else: out.append(cur); cur = word
    if cur: out.append(cur)
    for ln in out:
        d.text((x, y), ln, font=fnt, fill=fill); y += int(fnt.size * lead)
    return y

def finish(im, name, angle=0.0, blur=0.6, q=82, contrast=1.0, vignette=0.0):
    if angle: im = im.rotate(angle, resample=Image.BICUBIC, expand=False, fillcolor=(235, 232, 225))
    im = im.filter(ImageFilter.GaussianBlur(blur))
    im = ImageEnhance.Contrast(im).enhance(contrast)
    if vignette:
        a = np.asarray(im).astype(np.float32); h, w = a.shape[:2]
        yy, xx = np.mgrid[0:h, 0:w]
        grad = 1 - vignette * (xx / w)
        a *= grad[..., None]; im = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
    im.save(f"{OUT}/{name}.jpg", quality=q)

refs = {}
def page(n, fn):
    im = paper(); d = ImageDraw.Draw(im)
    ref, kw = fn(im, d)
    finish(im, f"sayfa{n:02d}", **kw)
    refs[n] = ref
    open(f"{OUT}/sayfa{n:02d}.txt", "w", encoding="utf-8").write(ref + "\n")

def p1(im, d):
    d.text((150, 130), "I. BÖLÜM", font=font(SANSB, 38), fill=(30, 25, 20))
    d.text((150, 200), "İşgal Altındaki Şehir", font=font(SERIFB, 54), fill=(25, 22, 20))
    y = wrap_draw(d, P1, font(SERIF, 36), 150, 330, W - 300)
    y = wrap_draw(d, P2, font(SERIF, 36), 150, y + 30, W - 300)
    d.text((W // 2 - 20, H - 130), "17", font=font(SERIF, 30), fill=(40, 35, 30))
    return "I. BÖLÜM\nİşgal Altındaki Şehir\n" + P1 + "\n" + P2 + "\n17", dict(angle=0, blur=0.5)
def p2(im, d):
    y = wrap_draw(d, SMALL, font(SERIF, 24), 130, 140, W - 260, lead=1.35)
    y = wrap_draw(d, SMALL, font(SERIF, 24), 130, y + 24, W - 260, lead=1.35)
    d.text((W // 2 - 20, H - 120), "42", font=font(SERIF, 26), fill=(40, 35, 30))
    return SMALL + "\n" + SMALL + "\n42", dict(blur=0.7)
def p3(im, d):
    d.text((150, 130), "Sivas Kongresi ve Sonrası", font=font(SERIFB, 50), fill=(25, 22, 20))
    cw = (W - 300 - 60) // 2
    wrap_draw(d, COL1 + " " + COL1, font(SERIF, 30), 150, 260, cw)
    wrap_draw(d, COL2 + " " + COL2, font(SERIF, 30), 150 + cw + 60, 260, cw)
    d.line([(150 + cw + 30, 250), (150 + cw + 30, 1500)], fill=(150, 145, 135), width=2)
    d.text((W // 2 - 20, H - 120), "63", font=font(SERIF, 28), fill=(40, 35, 30))
    return "Sivas Kongresi ve Sonrası\n" + COL1 + " " + COL1 + "\n" + COL2 + " " + COL2 + "\n63", dict(blur=0.6)
def p4(im, d):
    # "fotoğraf": gradyanlı, gürültülü görüntü + altyazı
    ph = np.zeros((900, 1200, 3), np.float32)
    yy, xx = np.mgrid[0:900, 0:1200]
    ph[..., 0] = 90 + 80 * np.sin(xx / 170.0) * np.cos(yy / 230.0) + 40 * (yy / 900)
    ph[..., 1] = 100 + 60 * np.cos(xx / 140.0) + 30 * np.sin(yy / 110.0)
    ph[..., 2] = 120 + 70 * np.sin((xx + yy) / 200.0)
    ph += np.random.normal(0, 14, ph.shape)
    phim = Image.fromarray(np.clip(ph, 0, 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(2)).convert("L").convert("RGB")
    im.paste(phim, (200, 260))
    cap = "Resim 4. Haliç'ten Galata Köprüsü'ne bakış, 1919."
    d.text((200, 1220), cap, font=font(SERIF, 30), fill=(30, 26, 22))
    body = "Fotoğrafta görülen vapurlar, işgal döneminde limana giren yük gemilerinin tipik örnekleridir."
    wrap_draw(d, body, font(SERIF, 32), 200, 1330, W - 400)
    return cap + "\n" + body, dict(blur=0.8, q=78)
def p5(im, d):
    # "harita": poligonlar, çizgiler ve etiketler
    d.rectangle([160, 200, W - 160, 1500], outline=(60, 55, 50), width=4)
    d.polygon([(300, 500), (700, 380), (1100, 520), (1250, 900), (900, 1250), (420, 1100)], fill=(200, 215, 190), outline=(70, 90, 60))
    d.line([(300, 500), (500, 760), (700, 900), (1000, 700)], fill=(90, 70, 50), width=5)
    d.line([(420, 1100), (700, 900), (900, 1250)], fill=(120, 80, 40), width=3)
    labels = [("İstanbul", 420, 480), ("Çanakkale", 470, 1130), ("Ankara", 880, 840), ("Sivas", 1010, 650), ("Erzurum", 1150, 880)]
    for t, x, y in labels: d.text((x, y), t, font=font(SANSB, 30), fill=(20, 20, 20)); d.ellipse([x - 16, y + 8, x - 4, y + 20], fill=(180, 30, 30))
    d.text((200, 1540), "Harita 2. Milli Mücadele dönemi başlıca merkezler", font=font(SERIF, 30), fill=(30, 26, 22))
    ref = "İstanbul\nSivas\nAnkara\nErzurum\nÇanakkale\nHarita 2. Milli Mücadele dönemi başlıca merkezler"
    return ref, dict(blur=0.7)
def p6(im, d):
    y = wrap_draw(d, FOOT_BODY, font(SERIF, 34), 150, 160, W - 300)
    y = wrap_draw(d, FOOT_BODY, font(SERIF, 34), 150, y + 28, W - 300)
    d.line([(150, 1800), (600, 1800)], fill=(60, 55, 50), width=2)
    y2 = wrap_draw(d, FOOT1, font(SERIF, 22), 150, 1820, W - 300, lead=1.3)
    y2 = wrap_draw(d, FOOT2, font(SERIF, 22), 150, y2 + 4, W - 300, lead=1.3)
    return FOOT_BODY + "\n" + FOOT_BODY + "\n" + FOOT1 + "\n" + FOOT2, dict(blur=0.6)
def p7(im, d):
    d.text((150, 140), "Tablo 3. Seçilmiş şehirlerde nüfus", font=font(SANSB, 34), fill=(25, 22, 20))
    xs = [150, 400, 800, 1150]; y = 260; rh = 90
    ref = ["Tablo 3. Seçilmiş şehirlerde nüfus"]
    for r, row in enumerate(TABLE):
        for c, cell in enumerate(row):
            d.text((xs[c] + 12, y + 24), cell, font=font(SANSB if r == 0 else SANS, 30), fill=(25, 22, 20))
        d.line([(150, y), (W - 150, y)], fill=(60, 55, 50), width=2)
        y += rh
        ref.append(" ".join(row))
    d.line([(150, y), (W - 150, y)], fill=(60, 55, 50), width=2)
    for x in xs + [W - 150]: d.line([(x, 260), (x, y)], fill=(60, 55, 50), width=2)
    return "\n".join(ref), dict(blur=0.6)
def p8(im, d):
    y = 160; ref = []
    for h, b in HEAD_BODY:
        d.text((150, y), h, font=font(SANSB, 40), fill=(25, 22, 20)); y += 90
        y = wrap_draw(d, b, font(SERIF, 34), 150, y, W - 300) + 50
        ref += [h, b]
    return "\n".join(ref), dict(blur=0.6)
def p9(im, d):
    # eski basım: soluk, koyu gri, gürültülü, düşük kontrast
    paper_old = paper(tint=(226, 214, 186)); im.paste(paper_old); d = ImageDraw.Draw(im)
    txt = P3 + " " + P3
    y = wrap_draw(d, txt, font(SERIF, 30), 160, 200, W - 320, fill=(70, 62, 55), lead=1.4)
    d.text((W // 2 - 30, H - 120), "108", font=font(SERIF, 26), fill=(80, 70, 62))
    # leke ve çizgi
    for _ in range(40):
        x, yy = random.randint(0, W), random.randint(0, H); r = random.randint(2, 6)
        d.ellipse([x, yy, x + r, yy + r], fill=(200, 188, 160))
    return txt + "\n108", dict(blur=1.1, q=70, contrast=0.85)
def p10(im, d):
    y = wrap_draw(d, P1, font(SERIF, 34), 150, 170, W - 300)
    y = wrap_draw(d, P3, font(SERIF, 34), 150, y + 28, W - 300)
    return P1 + "\n" + P3, dict(angle=1.2, blur=0.9, q=75, vignette=0.28)
def p11(im, d):
    names = ("Mondros, Mudanya, Lozan, Sevr ve Kuvâ-yi Milliye; 30 Ekim 1918, 15 Mayıs 1919, 23 Nisan 1920, 9 Eylül 1922. "
             "Şişli, Çengelköy, Üsküdar, Kuzguncuk, Kadıköy, Beşiktaş, Eyüpsultan, Çemberlitaş, Süleymaniye.")
    d.text((150, 150), "Önemli Tarihler ve Yer Adları", font=font(SERIFB, 46), fill=(25, 22, 20))
    y = wrap_draw(d, names, font(SERIF, 36), 150, 270, W - 300)
    y = wrap_draw(d, names, font(SERIF, 36), 150, y + 30, W - 300)
    return "Önemli Tarihler ve Yer Adları\n" + names + "\n" + names, dict(blur=0.6)
def p12(im, d):
    y = wrap_draw(d, MIXED, font(SERIF, 34), 150, 170, W - 300)
    y = wrap_draw(d, MIXED, font(SERIF, 34), 150, y + 28, W - 300)
    return MIXED + "\n" + MIXED, dict(blur=0.6)

for n, fn in enumerate([p1, p2, p3, p4, p5, p6, p7, p8, p9, p10, p11, p12], 1): page(n, fn)
print("ok", len(refs))
