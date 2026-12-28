# İngilizce sentetik kitap (özgün metin). Kullanım: gen_book_en.py ÇIKTI [yol]; doğru metin dogru.txt'ye yazılır.
import sys, os, pyphen
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'gen_book.py'), encoding='utf8').read()
exec(src[:src.index("A = P(); A.y = 300; A.c('Emine")])
hy = pyphen.Pyphen(lang='en_GB')
def cuts(w): return [c for c in hy.positions(w.rstrip('.,;:')) if 2 <= c <= len(w) - 3]
GT = []; _para = P.para
def para(s, t, *a, **k): GT.append(t); _para(s, t, *a, **k)
P.para = para
A = P(); A.y = 300; A.c('Margaret Holloway', 48); A.y = 780; A.c('The Harbour', 84, True); A.c('Under Watch', 84, True); A.y = 1950; A.c('Lantern Hill Press', 40); A.save(1)
A = P(); A.y = 900
for t in ['First published in 2014 by Lantern Hill Press', 'Copyright © Margaret Holloway, 2014', 'All rights reserved. No part of this book may be', 'reproduced without permission of the publisher.', 'ISBN 978-0-306-40615-7', 'Cover design by Peter Lane', 'Printed and bound in Great Britain']: A.l(t)
A.save(2, .3)
A = P(); A.y = 260; A.c('CONTENTS', 50, True); A.y += 80
for t, n, x in [('Preface', '7', 190), ('Abbreviations', '9', 190), ('Chapter One: A City of Ferries', '10', 190), ('Customs and Cargo', '11', 250), ('Chapter Two: Night Routes', '12', 190), ('Bibliography', '14', 190), ('Index', '121', 190)]: A.toc(t, n, x)
A.y = 2120; A.c('5', 32); A.save(3, -.6)
A = P(); A.y = 300; A.c('PREFACE', 54, True); A.y += 90
A.para('It is far easier to criticise a book of this kind than to write one. Compressing a complicated and crowded history into a small volume will disappoint every specialist whose particular subject has been shortened, simplified or left out altogether. I am aware of the difficulty, and I accept the responsibility for whatever misunderstandings remain in these pages.')
A.para('Some of the limits belong to the work itself: writing history is never the simple repetition of an agreed story. The materials that reach us from the past are a disorderly heap, and the historian must give that heap an intelligible shape. The well-known accounts of the harbour were written by outsiders, and their judgements were under-', endcut=True)
A.y = 2130; A.c('7', 32); A.save(4)
A = P(); A.y = 150; A.l('8 • Preface', 28); A.y = 260
A.para('standably partial; the reader should keep this in mind.', indent=0)
A.para('I am grateful to the colleagues and friends who read the manuscript and offered valuable comments; they saved me from errors of fact and from careless interpretation. Finally, I wish to thank my husband and our three children for their willingness to live with this project.')
A.save(5, .8)
A = P(); A.y = 300; A.c('ABBREVIATIONS', 54, True); A.y += 60
for t in ['HMC: Harbour Master’s Correspondence', 'PRO: Public Record Office', 'ibid.: in the same place']: A.l(t, 36); A.y += 30
A.y = 2130; A.c('9', 32); A.save(6)
A = P(); A.y = 320; A.c('CHAPTER ONE', 44, True); A.y += 20; A.c('A City of Ferries', 58, True); A.y += 110
A.para("In the winter of 1919 the daily life of the port changed beyond recognition. Guard posts appeared on both shores of the strait, and passengers waiting at the landing stages were searched without explanation.^1 There was an extraordinary traffic of messages in those weeks,^2 and everybody tried to become accustomed to the new arrangements")
A.rule(1900); A.note(1, "For incidents along the waterfront see the newspapers of the period.")
A.note(2, "See Whitcombe, Letters from the Quay, p. 45. The telegraph office kept its own registers; a considerable part of these registers")
A.y = 2130; A.c('10', 32); A.save(7)
A = P(); A.y = 150; A.l('A City of Ferries   11', 28, 1000); A.y = 260
A.para('and ordinary business slowly found its rhythm again.', indent=0); A.y += 60
A.c('Customs and Cargo', 40, True); A.y += 40
A.para("The cargo of every incoming vessel was entered in a ledger. Goods moved from the warehouses to the villages on the opposite shore, and from there along forgotten twentieth-century tracks into the interior.^3 The convoys became more frequent^4 after the spring.")
A.rule(1880); A.note('', "is now missing."); A.note(3, "Ibid., p. 52."); A.note(4, "PRO, Foreign Office papers, file 12."); A.y = 2130; A.save(8)
A = P(); A.y = 320; A.c('CHAPTER TWO', 44, True); A.y += 20; A.c('Night Routes', 58, True); A.y += 110
A.para('Shopkeepers, dockers and ferry crews put together the small details they had noticed and followed the movements of the patrols.^1 The routes were used only after midnight.'); A.rule(1960); A.note(1, 'Ashdown, Governments of the Straits, p. 110.'); A.y = 2130; A.c('12', 32); A.save(9)
A = P(); A.y = 300; A.c('BIBLIOGRAPHY', 54, True); A.y += 60
for t in ['Ashdown, Simon. Governments of the Straits. London: Cedar, 1976.', 'Whitcombe, Nora. Letters from the Quay. New York: Harrow, 1993.']: A.para(t, indent=0); A.y += 20
A.y = 2130; A.c('14', 32); A.save(10)
open(f'{OUT}/dogru.txt', 'w', encoding='utf8').write('\n'.join(GT))
