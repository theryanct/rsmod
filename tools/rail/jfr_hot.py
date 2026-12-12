import json,sys,collections
d=json.load(open(sys.argv[1],encoding='utf-8'))
evs=d['recording']['events']
windows=[(a,b) for a,b in (w.split('/') for w in sys.argv[2:])]  # HH:MM:SS/HH:MM:SS local
threads=collections.Counter(); tops=collections.Counter(); frames=collections.Counter(); n=0
for e in evs:
    v=e['values']; t=v['startTime'][11:19]  # local offset in string
    if not any(a<=t<=b for a,b in windows): continue
    th=(v.get('sampledThread') or {}).get('javaName') or '?'
    threads[th]+=1
    if th!='game': continue
    n+=1
    st=[f"{f['method']['type']['name']}.{f['method']['name']}" for f in v['stackTrace']['frames']]
    tops[' < '.join(st[:4])]+=1
    for s in set(st): frames[s]+=1
print('threads:',threads.most_common(6)); print('game samples:',n)
print('--- top stacks (4 frames)'); [print(c,s) for s,c in tops.most_common(8)]
print('--- frames by inclusive samples (rsmod only)')
for s,c in frames.most_common(60):
    if 'rsmod' in s: print(c,s)
