import sys,re
for p in sys.argv[1:]:
    s=open(p,encoding='utf-8',newline='').read()
    pat=re.compile(r'<<<<<<< [^\n]*\n(.*?)=======\r?\n(.*?)>>>>>>> [^\n]*\n',re.S)
    def u(m):
        out=[]; 
        for l in (m.group(1)+m.group(2)).splitlines(True):
            if l not in out: out.append(l)
        return ''.join(out)
    n=len(pat.findall(s)); s=pat.sub(u,s); open(p,'w',encoding='utf-8',newline='').write(s); print(p,n,'hunks')
