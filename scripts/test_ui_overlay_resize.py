"""Replay the actual UI prepare/resize/clear methods with an image-lifetime adapter.

Multiple contributors can prepare the shared UI target in one frame. Recreating it
must invalidate that image's clear latch; this checks the resource path, not GPU pixels.
"""
from pathlib import Path
import subprocess
import tempfile
import sys

ROOT=Path(__file__).resolve().parents[1]
source=(ROOT/'src/main/java/dev/comfyfluffy/caustica/rt/RtUiOverlay.java').read_text(encoding='utf-8')
if '--baseline' in sys.argv:
    source=subprocess.check_output(['git','show','HEAD:src/main/java/dev/comfyfluffy/caustica/rt/RtUiOverlay.java'],cwd=ROOT).decode('utf-8')
def method(signature):
    start=source.index(signature)
    opening=source.index('{',start)
    depth=1;end=opening+1
    while depth:
        depth+=(source[end]=='{')-(source[end]=='}');end+=1
    return source[start:end]

java=r'''
class OverlayResizeFixture {
    static class Image { boolean cleared; }
    static class RenderTarget {
        int width,height; boolean useDepth=true; Image color=new Image(),depth=new Image();
        RenderTarget(int w,int h){width=w;height=h;}
        Image getColorTexture(){return color;} Image getDepthTexture(){return depth;}
    }
    static class GpuFormat {static final Object RGBA8_UNORM=new Object();}
    static class TextureTarget extends RenderTarget {
        TextureTarget(String label,int w,int h,boolean d,Object format){super(w,h);useDepth=d;}
        void resize(int w,int h){width=w;height=h;color=new Image();depth=new Image();}
    }
    static class CommandEncoder {
        void clearColorAndDepthTextures(Image color,Object clear,Image depth,double value){color.cleared=true;depth.cleared=true;}
        void clearColorTexture(Image color,Object clear){color.cleared=true;}
    }
    static class Device {CommandEncoder createCommandEncoder(){return new CommandEncoder();}}
    static class RenderSystem {static Device getDevice(){return new Device();}}
    static TextureTarget overlay;
    static final Object TRANSPARENT=new Object();
    static boolean overlayClearedThisFrame,usedThisFrame;
    PRODUCTION
    static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    public static void main(String[]args){
        beginFrame();
        var full=new RenderTarget(2560,1440);var small=new RenderTarget(854,480);
        require(prepare(full).color.cleared,"initial overlay not cleared");
        Image previous=overlay.color;
        require(prepare(small).color.cleared,"BUG: resized overlay is sampled before its new image was cleared");
        require(previous!=overlay.color,"fixture did not replace the backing image");
        require(prepare(small).color.cleared,"unchanged target lost its clear state");
        require(prepare(full).color.cleared,"growing target reused a stale clear latch");
        require(prepare(small).color.cleared,"repeated same-frame resize was not cleared");
        beginFrame();require(prepare(small).color.cleared,"next-frame preparation failed");
        System.out.println("production UI overlay: each replacement image cleared; same-frame resize and next frame pass");
    }
}
'''.replace('PRODUCTION','\n'.join(method(s) for s in ['public static void beginFrame(',
    'private static TextureTarget prepare(','private static TextureTarget ensureSized(']))
with tempfile.TemporaryDirectory(prefix='caustica-ui-resize-') as tmp:
    folder=Path(tmp);path=folder/'OverlayResizeFixture.java';path.write_text(java,encoding='utf-8')
    subprocess.run([r'D:\program\java25\bin\javac.exe',str(path)],check=True)
    subprocess.run([r'D:\program\java25\bin\java.exe','-cp',str(folder),'OverlayResizeFixture'],check=True)
