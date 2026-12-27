"""Run the actual optional provider without a GPU; retain real pinned DH holders."""
from pathlib import Path
import hashlib,json,os,subprocess
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'build/dh-capture-retry-checks';OUT.mkdir(parents=True,exist_ok=True)
JAVA=Path(os.environ.get('JAVA_HOME','D:/program/java25'))/'bin'
relative='build/lod-compat/references/downloads/DistantHorizons-3.3.0-26.2-fabric-neoforge.jar'
fallback=next((base/relative for base in [ROOT]+list(ROOT.parents) if (base/relative).is_file()),ROOT/'.toolchain/compat/DistantHorizons-3.3.0-26.2-fabric-neoforge.jar')
DH=Path(os.environ.get('CAUSTICA_DH_JAR',str(fallback)))
assert DH.is_file(),'Set CAUSTICA_DH_JAR to the pinned official DH3.3.0 JAR'
library=Path(os.environ.get('MINECRAFT_LIBRARIES','E:/Minecraft/.minecraft/libraries'))
jars=[DH]
for prefix in ['org/apache/logging/log4j','org/slf4j','org/joml','it/unimi/dsi/fastutil','org/apache/commons','commons-io','commons-codec','com/google/guava','com/google/code/gson']:
 jars+=sorted((library/prefix).rglob('*.jar'))
cp=';'.join(str(p) for p in jars);production=ROOT/'src/main/java/dev/comfyfluffy/caustica/compat/dh';fixtures=ROOT/'src/test/fixtures/dh-capture'
files=[production/(n+'.java') for n in ['LodMeshSource','DhCaptureRetryPolicy','DhLodMeshes']]+[ROOT/'src/main/java/dev/comfyfluffy/caustica/rt/RtLodCut.java']+[fixtures/'CausticaMod.java',fixtures/'DhCaptureRetryContracts.java',fixtures/'DhCapturePlannerDriver.java']
quote=lambda p:'"'+str(p).replace('\\','/')+'"'
argfile=OUT/'javac.args';argfile.write_text('\n'.join(['-proc:none','-cp',quote(cp),'-d',quote(OUT)]+[quote(p) for p in files]),encoding='utf-8')
subprocess.run([str(JAVA/'javac.exe'),'@'+str(argfile)],check=True)
runfile=OUT/'java.args';runfile.write_text('\n'.join(['-Xmx512m','-cp',quote(str(OUT)+';'+cp),'dev.comfyfluffy.caustica.compat.dh.DhCaptureRetryContracts']),encoding='utf-8')
r=subprocess.run([str(JAVA/'java.exe'),'@'+str(runfile)],capture_output=True,text=True)
report={'exit':r.returncode,'stdout':r.stdout,'stderr':r.stderr,'sourceSha256':{p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in files},'dhJarSha256':hashlib.sha256(DH.read_bytes()).hexdigest(),'scope':'Actual provider, retry policy and RtLodCut joined CPU contracts; real pinned native holders/owner interfaces; native async reload and GPU resident/graphics acceptance simulated. No real native upload, decoder, TLAS, pixels or performance acceptance.'}
(OUT/'results.json').write_text(json.dumps(report,indent=2),encoding='utf-8');print(r.stdout);print(r.stderr);raise SystemExit(r.returncode)
