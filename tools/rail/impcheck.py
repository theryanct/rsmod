import sys,re,subprocess,os
root=os.getcwd()
decl={}
files=subprocess.run(["git","ls-files","*.kt"],capture_output=True,text=True).stdout.split()
for f in files:
    try: t=open(f,encoding="utf-8").read()
    except: continue
    m=re.search(r"^package ([\w.]+)",t,re.M)
    if not m: continue
    pk=m.group(1)
    for n in re.findall(r"^(?:public |internal |private )?(?:data |sealed |abstract |open |enum |annotation |value |inline |suspend |operator |infix )*(?:class|object|interface|typealias|fun(?: <[^>]+>)?|val|var|const val)\s+(?:[\w.<>?, ]+\.)?`?(\w+)`?",t,re.M):
        decl.setdefault(pk,set()).add(n)
bad=0
for f in sys.argv[1:]:
    for imp in re.findall(r"^import ([\w.]+)",open(f,encoding="utf-8").read(),re.M):
        pk,_,n=imp.rpartition(".")
        if pk.startswith(("jakarta","kotlin","java","org.junit")): continue
        ok=n in decl.get(pk,())
        if not ok:
            # Companion import: pkg.Class.Companion.X
            parts=imp.split(".")
            if "Companion" in parts: ok=True
        if not ok: bad+=1; print("UNRESOLVED",f.split("/")[-1],imp)
print("impcheck:",bad,"unresolved")
