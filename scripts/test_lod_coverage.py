"""Run pure production Java LOD coverage tests without resolving Minecraft or building shaders."""
import json
import os
from pathlib import Path
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "build/lod-coverage-checks"
OUT.mkdir(parents=True, exist_ok=True)
CACHE = Path(os.environ.get("GRADLE_USER_HOME", str(Path.home() / ".gradle"))) / "caches/modules-2/files-2.1"
jars = []
for group in ("org.junit.jupiter", "org.junit.platform", "org.opentest4j", "org.apiguardian"):
    jars.extend(str(path) for path in (CACHE / group).rglob("*.jar"))
assert jars, "Cached JUnit dependencies are required"
dependencies = OUT / "dependencies"
dependencies.mkdir(exist_ok=True)
for jar in jars:
    shutil.copyfile(jar, dependencies / Path(jar).name)
classpath = os.pathsep.join(str(path) for path in dependencies.glob("*.jar"))
runner = OUT / "LodCoverageTestRunner.java"
runner.write_text('''
package dev.comfyfluffy.caustica.rt.terrain;
public final class LodCoverageTestRunner {
    public static void main(String[] args) throws Exception {
        int count=0;
        for (var method: RtLodCoverageTest.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(org.junit.jupiter.api.Test.class)) {
                try { method.invoke(new RtLodCoverageTest()); }
                catch(java.lang.reflect.InvocationTargetException failure) {
                    throw new AssertionError(method.getName(), failure.getCause());
                }
                count++;
            }
        }
        if(count<8) throw new AssertionError("Coverage tests were not discovered");
        System.out.println("LOD_COVERAGE_TESTS="+count);
    }
}
''', encoding="utf-8")
java = Path(os.environ.get("JAVA_HOME", "D:/program/java25")) / "bin"
subprocess.run([str(java / "javac.exe"), "-cp", classpath, "-d", str(OUT),
                str(ROOT / "src/main/java/dev/comfyfluffy/caustica/rt/terrain/RtLodCoverage.java"),
                str(ROOT / "src/test/java/dev/comfyfluffy/caustica/rt/terrain/RtLodCoverageTest.java"),
                str(runner)], check=True)
result = subprocess.run([str(java / "java.exe"), "-cp", str(OUT) + os.pathsep + classpath,
                         "dev.comfyfluffy.caustica.rt.terrain.LodCoverageTestRunner"],
                        check=True, capture_output=True, text=True)
print(result.stdout.strip())
(OUT / "results.json").write_text(json.dumps({"status": "passed", "tests": 8,
    "scope": "actual pure Java coverage builder; no GPU or game acceptance"}, indent=2), encoding="utf-8")
