"""Cuts multilingual-e5-small down to the word pieces that Hebrew questions need."""
import glob,os,json,sqlite3,collections,numpy as np,onnx
from onnx import numpy_helper as nh
from tokenizers import Tokenizer
H=os.path.expanduser('~/.cache/huggingface/hub/')
f=lambda r,n: glob.glob(H+'models--'+r.replace('/','--')+'/snapshots/*/'+n)[0]
tk=Tokenizer.from_file(f('intfloat/multilingual-e5-small','tokenizer.json')); j=json.load(open(f('intfloat/multilingual-e5-small','tokenizer.json')))
print(j['normalizer'] if len(str(j['normalizer']))<300 else str(j['normalizer'])[:300]); print(j['pre_tokenizer']); print(j['model']['type'],j['model'].get('unk_id'),len(j['model']['vocab']), j['model']['vocab'][:6]); print(j['post_processor'] if len(str(j['post_processor']))<900 else '')
db=sqlite3.connect('app/src/main/assets/answers.db')
cnt=collections.Counter()
texts=[r[0] for q in('select norm from cat_name','select distinct norm from facet_name','select norm from alias') for r in db.execute(q)]
print(len(texts))
for i in range(0,len(texts),20000):
    for e in tk.encode_batch(texts[i:i+20000],add_special_tokens=False): cnt.update(e.ids)
vocab=j['model']['vocab']
heb=[i for i,(p,s) in enumerate(vocab) if all('\u05d0'<=c<='\u05ea' or c=='▁' for c in p)]
print('hebrew pieces',len(heb),'seen',len(cnt),'>=3',sum(v>=3 for v in cnt.values()))
one=[i for i,(p,s) in enumerate(vocab) if len(p.replace('▁',''))<=1 and ('0'<=p[-1]<='9' or 'a'<=p[-1]<='z' or p=='▁' )]
PRE=tk.encode('query: ',add_special_tokens=False).ids; print('prefix',tk.encode('query: ').tokens)
keep=sorted(set(range(4))|set(heb)|{i for i,v in cnt.items() if v>=5 and all(c in '▁0123456789abcdefghijklmnopqrstuvwxyz' or '\u05d0'<=c<='\u05ea' for c in vocab[i][0])}|set(one)|set(PRE))
print('keep',len(keep))
m=onnx.load(f('Xenova/multilingual-e5-small','onnx/model_quantized.onnx'))
for t in m.graph.initializer:
    if t.dims and t.dims[0]>200000:
        a=nh.to_array(t); print(t.name,a.shape,a.dtype); t.CopyFrom(nh.from_array(a[keep],t.name))
print([ (i.name) for i in m.graph.input],[o.name for o in m.graph.output], collections.Counter(n.op_type for n in m.graph.node).most_common(20), m.opset_import, m.ir_version)
os.makedirs("app/src/main/assets/model",exist_ok=True)
onnx.save(m,'app/src/main/assets/model/questions.onnx')
with open('app/src/main/assets/model/pieces.tsv','w') as o:
    o.write('#prefix\t'+' '.join(str(keep.index(x)) for x in PRE if vocab[x][0]!='▁')+'\n')
    for i in keep: o.write(f"{vocab[i][0]}\t{vocab[i][1]:.4f}\n")
print(os.path.getsize('app/src/main/assets/model/questions.onnx')/2**20,'MB')
