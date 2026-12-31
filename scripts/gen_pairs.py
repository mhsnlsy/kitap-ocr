"""core/.../LetterPairs.kt üretir: ı/i ve v/y karışınca oluşan yanlış → doğru sözcük çiftleri.
Kullanım: pip install zeyrek; python3 scripts/gen_pairs.py tr_full.txt   (hermitdave/FrequencyWords, content/2018/tr)"""
import collections, gzip, itertools, logging, os, re, sys
logging.disable(50)
import zeyrek
A = zeyrek.MorphAnalyzer(); ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../core/src')
def low(s): return s.replace('I', 'ı').replace('İ', 'i').lower()
lex = {low(l.strip()) for l in gzip.open(ROOT + '/jvmMain/resources/tr_words.txt.gz', 'rt', encoding='utf8')}
fr = collections.Counter()
for l in open(sys.argv[1], encoding='utf8'):
    a = l.rsplit(' ', 1)
    if a[0].isalpha(): fr[low(a[0])] += int(a[1])
def ok(w): return any(p for p in A._parse(w) if p)
SW = {'ı': 'i', 'i': 'ı', 'v': 'y', 'y': 'v'}; VULGAR = re.compile('sik|göt|amc|yara[kğ]')
# v/y'de çözümleyicinin tanımadığı biçim yabancı ad olabilir; yalnız elle seçilenler her zaman düzeltilir
wrong = dict(bev='bey', bov='boy', dive='diye', giv='giy', hev='hey', ivi='iyi', köv='köy', vok='yok', vani='yani', tüv='tüy', ıki='iki', ıse='ise', ıçin='için', ıle='ile', ıyi='iyi', ıçe='içe'); rare = {}
for w, f in fr.most_common(60000):
    if f < 30 or len(w) < 2 or w not in lex or VULGAR.search(w) or not ok(w): continue
    ix = [i for i, c in enumerate(w) if c in 'ıi']; vs = set()
    for r in {1, 2, len(ix)}:
        for c in itertools.combinations(ix, r) if 0 < r <= len(ix) <= 7 else []: vs.add(''.join(SW[x] if i in c else x for i, x in enumerate(w)))
    vy = {w[:i] + SW[c] + w[i + 1:] for i, c in enumerate(w) if c in 'vy'}
    for v in vs | vy:
        if v not in lex and len(v) > 3 or f < 5 * max(fr[v], 1): continue
        good = ok(v)
        if not good and v in vs: t = wrong
        elif f >= 20 * max(fr[v], 1) and good and not (v in vs and len(v) > 3 and v.count('ı') > w.count('ı')): t = rare
        else: continue
        if v not in t or fr[t[v]] < f: t[v] = w
for v in list(rare): 
    if v in wrong: del rare[v]
p = [f'{a} {b}' for a, b in sorted(wrong.items())]; h = len(p) // 2; q = [f'{a} {b}' for a, b in sorted(rare.items())]
F = ROOT + '/commonMain/kotlin/tr/kitapocr/core/LetterPairs.kt'; s = open(F, encoding='utf8').read()
for n, x in (('W1', p[:h]), ('W2', p[h:]), ('R', q)): s = re.sub(f'const val {n} = ".*"', lambda m: f'const val {n} = "{" ".join(x)}"', s)
open(F, 'w', encoding='utf8').write(s); print(len(p), len(q))
