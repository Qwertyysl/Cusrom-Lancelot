import json,random,sys
K="PID_On PID_Po PID_Pu PID_I PID_I_Init PID_I_High PID_I_Low PID_Do PID_Du UclampMin_On UclampMin_Init UclampMin_High UclampMin_Low SamplingWindow_P SamplingWindow_I SamplingWindow_D ReportingRateLimitNs TargetTimeFactor StaleTimeFactor".split()
seed=int(sys.argv[1]); base=json.load(open('cf/%s.json'%['asal','seimbang','laju'][seed%3])); a=base['AdpfConfig'][0]
if seed>=12:
    r=random.Random(seed); hi=r.randrange(200,1025)
    a.update(PID_On=r.random()<.9,PID_Po=r.uniform(0,10),PID_Pu=r.uniform(0,6),PID_I=r.choice([0.0,.001,.01]),PID_I_High=r.randrange(1,900),PID_I_Low=-r.randrange(0,200),PID_Do=r.uniform(0,900),PID_Du=r.uniform(0,300),UclampMin_On=True,UclampMin_High=hi,UclampMin_Init=r.randrange(hi),UclampMin_Low=r.randrange(0,100),SamplingWindow_P=r.randrange(6),SamplingWindow_I=r.randrange(6),SamplingWindow_D=r.randrange(6),ReportingRateLimitNs=r.choice([1,16666666,166666660]),TargetTimeFactor=r.choice([1.0,.8,1.2]),StaleTimeFactor=r.uniform(1,30))
json.dump(base,open(f'cf/{seed}.json','w'))
v=[a[k] for k in K]+[a.get('UclampMin_LoadReset',a['UclampMin_High'])]
open(f'cf/{seed}.txt','w').write(' '.join(repr(float(x)) if not isinstance(x,bool) else str(int(x)) for x in v))
