"""Run the production before-hand routing body with inert render adapters.

The original seam always paints an LDR raster hand over the RT world. A hand
successfully submitted as RT geometry must suppress that draw; failed/skipped
frames must still draw vanilla, including restoring overrides on exceptions.
This checks routing, not in-game radiance or Vulkan execution.
"""
from pathlib import Path
import subprocess
import tempfile
import sys

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "src/main/java/dev/comfyfluffy/caustica/mixin/GameRendererMixin.java"


def body(source, name):
    start = source.index("{", source.index("private void " + name))
    depth = 1
    end = start + 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start + 1:end - 1]


def main():
    source = SOURCE.read_text(encoding="utf-8")
    if '--baseline' in sys.argv:
        source = subprocess.check_output(['git','show','HEAD:src/main/java/dev/comfyfluffy/caustica/mixin/GameRendererMixin.java'],cwd=ROOT).decode('utf-8')
    production = body(source, "caustica$redirectHandToOverlay")
    fixture = r'''
class HandRoutingFixture {
    Object mainRenderTarget = new Object();
    static class GameRenderer {}
    static class CameraRenderState {}
    interface Matrix4fc {}
    interface Operation<T> { T call(Object... args); }
    static class RtFirstPerson {
        static final RtFirstPerson INSTANCE = new RtFirstPerson();
        boolean submitted;
        boolean renderedThisFrame() { return submitted; }
    }
    static class RtUiOverlay {
        static int begins, ends;
        static boolean enabled() { return true; }
        static void beginOutputRedirect(Object target) { begins++; }
        static void endOutputRedirect() { ends++; }
    }
    void route(GameRenderer self, CameraRenderState cameraState, float deltaPartialTick,
               Matrix4fc modelViewMatrix, Operation<Void> original) {
        PRODUCTION_BODY
    }
    static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        var seam = new HandRoutingFixture();
        int[] rasterDraws = {0};
        Operation<Void> raster = ignored -> { rasterDraws[0]++; return null; };
        RtFirstPerson.INSTANCE.submitted = true;
        seam.route(null, null, 0, null, raster);
        require(rasterDraws[0] == 0, "BUG: a submitted RT hand is overwritten by the LDR raster/UI draw");
        require(RtUiOverlay.begins == 0, "RT hand must not populate the FG UI resource");
        RtFirstPerson.INSTANCE.submitted = false;
        seam.route(null, null, 0, null, raster);
        require(rasterDraws[0] == 1, "missing vanilla fallback when RT hand is unavailable");
        require(RtUiOverlay.begins == 1 && RtUiOverlay.ends == 1, "fallback redirect not balanced");
        try { seam.route(null, null, 0, null, ignored -> { throw new IllegalStateException(); }); }
        catch (IllegalStateException expected) {}
        require(RtUiOverlay.begins == 2 && RtUiOverlay.ends == 2, "exception leaked raster output overrides");
        System.out.println("production hand routing: RT hand skips raster/UI; fallback and exception cleanup pass");
    }
}
'''.replace("PRODUCTION_BODY", production)
    java = Path(r"D:\program\java25\bin")
    with tempfile.TemporaryDirectory(prefix="caustica-hand-routing-") as tmp:
        folder = Path(tmp)
        source = folder / "HandRoutingFixture.java"
        source.write_text(fixture, encoding="utf-8")
        subprocess.run([str(java / "javac.exe"), str(source)], check=True)
        subprocess.run([str(java / "java.exe"), "-cp", str(folder), "HandRoutingFixture"], check=True)


if __name__ == "__main__":
    main()
