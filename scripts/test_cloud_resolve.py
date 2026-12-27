"""Execute the production cloud reconstruction shader with checked CPU textures."""
import os
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[1]
out = root / "build/cloud-resolve-tests"
out.mkdir(parents=True, exist_ok=True)
world = root / "shaders/world"
# C++ Slang lacks Std430 device pointers. Substitute only the frame input.
source = (world / "cloud_resolve.comp.slang").read_text("utf8")
source = source.replace("import cloud_screen;", "import cloud_screen;\nStructuredBuffer<WorldPush> frames;")
source = source.replace("ConstPtr<WorldPush>(screenPc.worldPushAddr)[0]", "frames[0]")
probe = out / "probe.slang"
probe.write_text(source.replace("void main(", "void probeResolve("), "utf8")
slang = Path(os.environ["VULKAN_SDK"]) / "Bin/slangc.exe"
subprocess.run([slang, probe, "-I", world, "-target", "cpp", "-o", out / "resolve.cpp"], check=True)
exe = out / "cloud_resolve.exe"
subprocess.run([os.environ.get("CLOUD_TEST_CXX", "D:/program/mingw64/bin/g++.exe"), "-std=c++17",
                "-O2", "-static", "-I", out, root / "src/test/cpp/cloud_resolve_runner.cpp",
                "-o", exe], check=True)
subprocess.run([exe], check=True)
