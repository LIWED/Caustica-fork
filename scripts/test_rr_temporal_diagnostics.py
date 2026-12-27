"""Exercise the production Java reset/logging expressions without a GPU."""
from pathlib import Path
import os
import re
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
rr = (root / "src/main/java/dev/comfyfluffy/caustica/rt/pipeline/RtDlssRr.java").read_text(encoding="utf-8")
native = (root / "native/ngx_shim/ngx_shim.cpp").read_text(encoding="utf-8")
config = (root / "src/main/java/dev/comfyfluffy/caustica/CausticaConfig.java").read_text(encoding="utf-8")
assert 'bool("caustica.rt.rrResetEveryFrame", "dlss-rr.reset-history-every-frame", false)' in config
reset = re.search(r"boolean resetThisFrame = .*?;", rr, re.S).group()
log = re.search(r"boolean logDiagnostics = .*?;", rr, re.S).group()
assert "resetThisFrame ? 1 : 0, frameMs" in rr
assert "maskSubmitted ? disocclusionMask.view : 0L" in rr
assert "maskSubmitted ? disocclusionMask.image : 0L" in rr
assert "maskSubmitted ? VK10.VK_FORMAT_R8_UNORM : 0" in rr
assert rr.index('throw new IllegalStateException("ngxshim_evaluate_dlssd failed') < rr.index("if (logDiagnostics)")
assert "lastResetEveryFrame = resetEveryFrame;" in rr
assert "lastMaskSubmitted = maskSubmitted;" in rr
assert rr.index("if (NgxRuntime.ngxFailed(rc))") < rr.index("return Evaluation.completed(maskSubmitted);")
assert "lastMaskRequested = maskRequested;" in rr
assert "loggedEvaluationDiagnostics = false;" in rr
assert re.search(r"eval\.InReset\s*=\s*reset", native)
source = """
class TemporalDiagnostics {
    public static void main(String[] args) {
        int count = 0;
        for (int i=0; i<128; i++) {
            boolean resetHistory=(i&1)!=0, resetEveryFrame=(i&2)!=0;
            boolean lastResetEveryFrame=(i&4)!=0, loggedEvaluationDiagnostics=(i&8)!=0;
            boolean maskSubmitted=(i&16)!=0, lastMaskSubmitted=(i&32)!=0;
            boolean maskRequested=(i&64)!=0;
            for(boolean lastMaskRequested:new boolean[]{false,true}) {
                """ + reset + "\n" + log + """
                boolean expectedReset = resetHistory || resetEveryFrame || (!resetEveryFrame && lastResetEveryFrame);
                boolean expectedLog = !(loggedEvaluationDiagnostics && resetEveryFrame==lastResetEveryFrame
                    && maskSubmitted==lastMaskSubmitted && maskRequested==lastMaskRequested);
                if(resetThisFrame!=expectedReset || logDiagnostics!=expectedLog) throw new AssertionError(i);
                count++;
            }
        }
        System.out.println(count+" production Java reset/log transition combinations passed");
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    path = Path(tmp) / "TemporalDiagnostics.java"
    path.write_text(source, encoding="utf-8")
    java = str(Path(os.environ["JAVA_HOME"]) / "bin/java.exe") if os.environ.get("JAVA_HOME") else "java"
    subprocess.run([java, str(path)], check=True)
