"""Read archived evidence and trusted offline registrations. No label scoring."""
from pathlib import Path
import hashlib,subprocess
for phase,pin in [('08b','06acbafa61cdf81709b756c933f467af27f92189'),('09a','f075ba8d075293911fdde59663d1e285f824201e'),('09b','b40e4b5d357f5bf7e86fef57ad86f371554562c0')]:
 d=Path('docs/snt-'+phase+'/evidence')
 manifest=d/'SHA256SUMS'
 rows=manifest.read_text().splitlines()
 assert len(rows)==10
 for row in rows+[hashlib.sha256(manifest.read_bytes()).hexdigest()+'  SHA256SUMS']:
  h,n=row.split()
  raw=(d/n).read_bytes()
  assert hashlib.sha256(raw).hexdigest()==h and subprocess.check_output(['git','show',pin+':'+(d/n).as_posix()])==raw
 print(phase, '10 verified',h)
import json
from research.baseline import artifacts as a,corpus as c
from constituent import registry as b,panel as p
from indexlab import pipeline as l
old=json.loads((a.HOME/'2776ba4c8965fd853d85aabab2c878c57078f79a587e7913043d4b55e122c37a.json').read_bytes())
for r in old:
 assert len(a.restore(r['model'],r['scenario'],r['dataset'],c.RIGHTS,c.ASOF)['models'])==51
for r in b.opened('blind','0a474a0ff76b87beef86c0bb50dc0c93d2788cfe5ced03d416a08280b3681c04',p.RIGHTS,p.NOW)[1]:
 assert len(b.restore(r,p.RIGHTS,p.NOW))==9
for r in l.opened('908321098c393ef234e81472abbd024705ebc6cc7a7199b5edd4f77e360e9eab','blind')[1]:
 assert len(l.restore(r,l.RIGHTS,l.NOW)[0])==9
print("3 + 3 + 3 registrations restored")