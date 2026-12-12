import re,sys
kinds={'ObjReferences':'obj','LocReferences':'loc','NpcReferences':'npc','VarpReferences':'varp','VarBitReferences':'varbit','TimerReferences':'timer','SeqReferences':'seq','QueueReferences':'queue','InterfaceReferences':'interface','ComponentReferences':'component','SpotanimReferences':'spotanim','SynthReferences':'synth','EnumReferences':'enum','InvReferences':'inv','ParamReferences':'param','ContentReferences':'content','HuntReferences':'hunt'}
def syms(k):
    try: return set(l.rstrip('\n').split('\t')[1] for l in open(f'.data/symbols/{k}.sym',encoding='utf-8') if '\t' in l)
    except FileNotFoundError: return None
# Always: no .sym may repeat an id or a name (the server fails install with NameIdOverlap).
# Usage: py -3 -I symcheck.py [refs.kt ...]   (run in the worktree root; exit 1 on any problem)
import glob,collections
rc=0
for f in sorted(glob.glob('.data/symbols/*.sym')):
    rows=[l.rstrip('\n').split('\t') for l in open(f,encoding='utf-8') if '\t' in l]
    for col,what in ((0,'id'),(1,'name')):
        dup=[v for v,c in collections.Counter(r[col] for r in rows if len(r)>col).items() if c>1]
        if dup: rc=1; print(f.replace('\\','/').split('/')[-1],'DUPLICATE',what+':',dup[:10])
if not sys.argv[1:]: print('symcheck: .sym duplicates', 'FOUND' if rc else 'none', '(pass refs .kt files to check find() names)')
for path in sys.argv[1:]:
    src=open(path,encoding='utf-8').read()
    for m in re.finditer(r'object (\w+)\s*:\s*(\w+)\(\)\s*\{(.*?)\n\}',src,re.S):
        k=kinds.get(m.group(2)); 
        if not k: continue
        S=syms(k)
        names=re.findall(r'find\("([^"$]+)"',m.group(3))
        dyn=re.findall(r'find\("([^"]*\$[^"]*)"',m.group(3))
        bad=[n for n in names if S is not None and n not in S]
        print(path.split('/')[-1],m.group(1),k,'missing:',bad,'(dynamic, unchecked:',len(dyn),')')
        if bad: rc=1
sys.exit(rc)
