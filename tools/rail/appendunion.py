import sys,re
# Concatenate both sides of every conflict hunk (ours then theirs), no dedupe: for appended TOML blocks.
for p in sys.argv[1:]:
    s=open(p,encoding='utf-8',newline='').read()
    pat=re.compile(r'<<<<<<< [^\n]*\n(.*?)=======\r?\n(.*?)>>>>>>> [^\n]*\n',re.S)
    n=len(pat.findall(s)); s=pat.sub(lambda m: m.group(1)+('' if m.group(1).endswith('\n\n') or not m.group(1) else '\n')+m.group(2), s)
    open(p,'w',encoding='utf-8',newline='').write(s); print(p,n,'hunks')
