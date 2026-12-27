# Ön bölümleri (iç kapak, künye, içindekiler, önsöz) ve bölümleri olan sentetik kitap: OCR -> derleme -> EPUB testi için
import sys, random
sys.path.insert(0, sys.argv[2] if len(sys.argv) > 2 else '/work')
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter
OUT = sys.argv[1]; W, H = 1600, 2300; random.seed(3); np.random.seed(3)
D = '/usr/share/fonts/truetype/dejavu/DejaVuSerif'
F = lambda s, b=False: ImageFont.truetype(D + ('-Bold' if b else '') + '.ttf', s)
V = 'aeıioöuüAEIİOÖUÜ'
def cuts(w):
    v = [i for i, c in enumerate(w) if c in V]; r = [(b if b - a == 1 else b - 1) for a, b in zip(v, v[1:])]
    return [c for c in r if c >= 2 and len(w) - c >= 2]
class P:
    def __init__(s): s.im = Image.new('RGB', (W, H), (240, 234, 220)); s.d = ImageDraw.Draw(s.im); s.y = 200
    def c(s, t, sz, b=False, gap=1.6): f = F(sz, b); s.d.text(((W - s.d.textlength(t, font=f)) / 2, s.y), t, font=f, fill=(30, 27, 25)); s.y += int(sz * gap)
    def l(s, t, sz=30, x=190, gap=1.5): s.d.text((x, s.y), t, font=F(sz), fill=(30, 27, 25)); s.y += int(sz * gap)
    def para(s, t, sz=36, x0=190, x1=1410, indent=60, endcut=False):
        f = F(sz); g = F(int(sz * .6)); ws = t.split(); x = x0 + indent; line = []
        def tl(w): a, _, n = w.partition('^'); return s.d.textlength(a, font=f) + (s.d.textlength(n, font=g) if n else 0)
        def ln(ws): return sum(tl(w) for w in ws) + s.d.textlength(' ', font=f) * (len(ws) - 1)
        def out(last):
            xs = x0 + indent if s.first else x0; tw = sum(tl(w) for w in line); sp = s.d.textlength(' ', font=f) if last or len(line) < 2 else (x1 - xs - tw) / (len(line) - 1)
            for w in line:
                a, _, n = w.partition('^'); s.d.text((xs, s.y), a, font=f, fill=(30, 27, 25))
                if n: s.d.text((xs + s.d.textlength(a, font=f), s.y - int(sz * .06)), n, font=g, fill=(30, 27, 25))
                xs += tl(w) + sp
            s.y += int(sz * 1.5); s.first = False
        s.first = True
        while ws:
            w = ws.pop(0); start = x0 + indent if s.first else x0
            if start + ln(line + [w]) <= x1: line.append(w); continue
            for k in reversed(cuts(w) if w.isalpha() or w[:-1].isalpha() else []):
                if start + ln(line + [w[:k] + '-']) <= x1: line.append(w[:k] + '-'); w = w[k:]; break
            out(False); line = []; ws.insert(0, w)
        if line: out(not endcut)
    def note(s, n, t, sz=28): s.first = False; s.para((f'^{n} ' if n else '') + t, sz, indent=0)
    def rule(s, y): s.y = y; s.d.line((190, y - 14, 560, y - 14), fill=(60, 55, 50), width=2)
    def toc(s, t, n, x=190):
        f = F(34); s.d.text((x, s.y), t, font=f, fill=(30, 27, 25)); a = x + s.d.textlength(t, font=f) + 14; b = 1410 - s.d.textlength(n, font=f)
        while a < b - 20: s.d.text((a, s.y), '.', font=f, fill=(30, 27, 25)); a += 18
        s.d.text((b, s.y), n, font=f, fill=(30, 27, 25)); s.y += 66
    def save(s, i, skew=0):
        im = s.im.rotate(skew, resample=Image.BICUBIC, fillcolor=(240, 234, 220)).filter(ImageFilter.GaussianBlur(.8))
        a = np.asarray(im).astype(np.float32); a *= np.linspace(.86, 1.02, W)[None, :, None]; a += np.random.normal(0, 4, a.shape)
        im = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)); im.save(f'{OUT}/k{i:02d}.jpg', quality=90); im.save(f'{OUT}/k{i:02d}.ppm')
A = P(); A.y = 300; A.c('Emine Karahan', 48); A.y = 780; A.c('İşgal Yıllarında', 84, True); A.c('İstanbul', 84, True); A.c('1918–1923', 44); A.y = 1950; A.c('Boğaziçi Kitapları', 40); A.save(1)
A = P(); A.y = 900
for t in ['Boğaziçi Kitapları – 214', 'Tarih Dizisi – 37']: A.l(t)
A.y += 40
for t in ['İşgal Yıllarında İstanbul, Emine Karahan', '© Boğaziçi Kitapları, 2019', 'Yayıncı Sertifika No: 12345', 'ISBN: 978-975-08-0294-2']: A.l(t)
A.y += 40
for t in ['Birinci Baskı: Ekim 2019, İstanbul', 'Editör: Selim Aydın', 'Kapak Tasarımı: Zeynep Çelik', 'Baskı ve Cilt: Yılmaz Matbaası, Topkapı, İstanbul']: A.l(t)
A.save(2, .3)
A = P(); A.y = 260; A.c('İÇİNDEKİLER', 50, True); A.y += 80
for t, n, x in [('Önsöz', '7', 190), ('Kısaltmalar', '9', 190), ('Birinci Bölüm: İşgal Altında Şehir', '10', 190), ('Limanlar ve Gümrükler', '11', 250), ('İkinci Bölüm: Gizli Yollar', '12', 190), ('Kaynakça', '14', 190), ('Dizin', '121', 190)]: A.toc(t, n, x)
A.y = 2120; A.c('5', 32); A.save(3, -.6)
A = P(); A.y = 300; A.c('ÖNSÖZ', 54, True); A.y += 90
A.para('Böyle bir kitabı eleştirmek yazmaktan çok daha kolaydır. Binlerce yıldır süregelen ve fazlasıyla karmaşık bir tarihi kısacık bir kitaba sığdırmaya kalkışmak; yıllardır ilgilendikleri özel alanlarının çarpıtılıp yanlış sunulduğunu, hatta gözardı edildiğini belirtecek çok sayıda uzmanın sayısız eleştirisine ister istemez neden olacaktır. Öte yandan, böylesine engin bir konunun kısa tarihi, her şeyi kapsamaya kalkışamaz.')
A.para('Bu sınırlamalar aslında bir ölçüde tarih yazmanın doğasında var: Tarih yazmak, yalnızca üzerinde anlaşılmış bir anlatının yeniden dile getirilmesi gibi basit bir şey değildir; geçmişten günümüze ulaşan malzemeler yığınına bir düzen verme işlemi olması gerekir. Dönemin sosyo-ekonomik koşulları bu düzenin ayrıl-', endcut=True)
A.y = 2130; A.c('7', 32); A.save(4)
A = P(); A.y = 150; A.l('8 • Önsöz', 28); A.y = 260
A.para('mazıdır; okur bunu göz önünde tutmalıdır.', indent=0)
A.para('Bu kitabın hazırlık aşamasındaki metnini okuyarak değerli yorumlarda bulunan meslektaşlarıma ve dostlarıma fazlasıyla müteşekkirim; beni olaylara ilişkin hatalar ve yersiz yorumlar yapmaktan kurtardılar. Son olarak, istekli oldukları için eşime ve üç çocuğuma teşekkür etmek isterim.')
A.save(5, .8)
A = P(); A.y = 300; A.c('KISALTMALAR', 54, True); A.y += 60
for t in ['BOA: Başbakanlık Osmanlı Arşivi', 'TTK: Türk Tarih Kurumu', 'age: Adı geçen eser']: A.l(t, 36); A.y += 30
A.y = 2130; A.c('9', 32); A.save(6)
A = P(); A.y = 320; A.c('BİRİNCİ BÖLÜM', 44, True); A.y += 20; A.c('İşgal Altında Şehir', 58, True); A.y += 110
A.para("Mondros Mütarekesi'nin ardından İstanbul'un işgali, şehrin gündelik yaşamını köklü biçimde değiştirdi. Boğaz'ın iki yakasında kurulan karakollar, Galata ve Kadıköy iskeleleri çevresinde sıkı bir denetim uyguluyordu.^1 Şehirde o günlerde oldukça yoğun bir haberleşme oldu,^2 ve herkes bu yeni düzene alışmaya çalıştı")
A.rule(1900); A.note(1, "Kordon çevresindeki olaylar için dönemin gazetelerine bakınız.")
A.note(2, "Bkz. Criss, İşgal Altında İstanbul, s. 45. Haberleşme düzeni için telgraf idaresinin kayıtları kullanılmıştır; bu kayıtların bir bölümü")
A.y = 2130; A.c('10', 32); A.save(7)
A = P(); A.y = 150; A.l('İşgal Altında Şehir   11', 28, 1000); A.y = 260
A.para('ve gündelik hayat yavaş yavaş yerine oturdu.', indent=0); A.y += 60
A.c('Limanlar ve Gümrükler', 40, True); A.y += 40
A.para("Limana giren her geminin yükü ayrıntılı olarak kayda geçiriliyordu. Şişli'deki depolardan Üsküdar'a, oradan da Anadolu'nun iç bölgelerine uzanan gizli yollar yeniden düzenlendi.^3 Kafileler 1919'da^4 sıklaştı.")
A.rule(1880); A.note('', "bugün kayıptır."); A.note(3, "age., s. 52."); A.note(4, "BOA, Dahiliye Nezareti, dosya 12."); A.y = 2130; A.save(8)
A = P(); A.y = 320; A.c('İKİNCİ BÖLÜM', 44, True); A.y += 20; A.c('Gizli Yollar', 58, True); A.y += 110
A.para('Çarşıdaki esnaf, liman işçileri ve vapur çalışanları, ellerindeki küçük ayrıntıları birleştirerek işgal kuvvetlerinin hareketlerini izliyordu.^1 Yollar geceleri kullanılırdı.'); A.rule(1960); A.note(1, 'Akşin, İstanbul Hükümetleri, s. 110.'); A.y = 2130; A.c('12', 32); A.save(9)
A = P(); A.y = 300; A.c('KAYNAKÇA', 54, True); A.y += 60
for t in ['Akşin, Sina. İstanbul Hükümetleri ve Milli Mücadele. İstanbul: Cem, 1976.', 'Criss, Nur Bilge. İşgal Altında İstanbul. İstanbul: İletişim, 1993.']: A.para(t, indent=0); A.y += 20
A.y = 2130; A.c('14', 32); A.save(10)
