import re,sys,unicodedata,glob
TR=set("ıİşŞğĞçÇöÖüÜ")
def norm(s): return re.sub(r"\s+"," ",unicodedata.normalize("NFC",s)).strip()
def lev(a,b):
    p=list(range(len(b)+1))
    for i,x in enumerate(a,1):
        c=[i]
        for j,y in enumerate(b,1): c.append(min(p[j-1]+(x!=y),p[j]+1,c[j-1]+1))
        p=c
    return p[-1]
def ops(a,b):
    n,m=len(a),len(b); d=[[0]*(m+1) for _ in range(n+1)]
    for i in range(n+1): d[i][0]=i
    for j in range(m+1): d[0][j]=j
    for i in range(1,n+1):
        for j in range(1,m+1): d[i][j]=min(d[i-1][j-1]+(a[i-1]!=b[j-1]),d[i-1][j]+1,d[i][j-1]+1)
    i,j=n,m; tr=0
    while i or j:
        if i and j and d[i][j]==d[i-1][j-1]+(a[i-1]!=b[j-1]):
            if a[i-1]!=b[j-1] and (a[i-1] in TR or b[j-1] in TR): tr+=1
            i-=1;j-=1
        elif i and d[i][j]==d[i-1][j]+1:
            if a[i-1] in TR: tr+=1
            i-=1
        else:
            if b[j-1] in TR: tr+=1
            j-=1
    return tr
def evaluate(refdir,hypdir,suffix,label):
    te=tc=tw=twe=ttr=0
    rows=[]
    for f in sorted(glob.glob(refdir+"/sayfa*.txt")):
        n=f.split("/")[-1][:-4]
        r=norm(open(f,encoding="utf-8").read()); h=norm(open(f"{hypdir}/{n}{suffix}",encoding="utf-8").read())
        e=lev(r,h); we=lev(r.split(),h.split()); tr=ops(r,h)
        te+=e;tc+=len(r);twe+=we;tw+=len(r.split());ttr+=tr
        rows.append((n,e/len(r),we/len(r.split()),tr))
    print(label,"CER %.4f WER %.4f TrHata %d"%(te/tc,twe/tw,ttr))
    return rows
if __name__=="__main__":
    for lab,d,s in [("Paddle","/work/out",".paddle.txt"),("Tess best","/work/out/tess_best",".txt"),("Tess fast","/work/out/tess_fast",".txt")]:
        rows=evaluate("/work/testset",d,s,lab)
        print("  "+" ".join("%s:%.3f"%(n[-2:],c) for n,c,w,t in rows))
