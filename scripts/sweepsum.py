import re,sys,collections
d=collections.defaultdict(list)
for l in open(sys.argv[1],encoding='utf-8'):
    m=re.search(r'SWEEP (\w+)-(off|c1|all)(-busy)?-(\d+) (\S+)',l)
    if m: d[(m[2],m[3] or '',m[1])].append(m[5])
print(f"{'switches':9}{'page':7}{'time-out':9}{'n':>3} never  >5s  slowest ms")
for k in sorted(d):
    v=d[k]; nums=[int(x) for x in v if x!='never']
    print(f"{k[0]:9}{'busy' if k[1] else 'still':7}{k[2]:9}{len(v):3} {v.count('never'):5} {sum(x>5000 for x in nums):4}  {max(nums) if nums else '-'}")
