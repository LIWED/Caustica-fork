"""Prepare a disposable Minecraft profile with a finite wedge and two depth targets."""
from pathlib import Path
import argparse
from io import BytesIO
import json
import math
import re
import shutil
import subprocess
import sys
import zipfile
from PIL import Image

repo = Path(__file__).resolve().parents[3]
old = repo.parent / "Caustica-26.3/build"
root = repo / "build/psr-p23a"
sys.path.insert(0, str(old / "dh-first-appearance"))
from run_matrix import GAME, JAVA, NEW, arg_file, fabric_api, version_files

parser = argparse.ArgumentParser()
parser.add_argument("mode", choices=("preflight", "prism", "aligned", "observed", "integer", "direction", "mixed", "mixed-retry", "mixed-control", "mapped", "mapped-exit", "mapped-exit-round", "mapped-exit-bounds", "mapped-exit-hemi", "mapped-exit-reflect", "mapped-exit-reflect-origin", "mapped-exit-reflect-history", "mapped-exit-reflect-motion", "accept", "accept-retry", "accept-final", "accept-motion", "accept-motion-final", "two-pane-final", "two-pane-facets", "two-pane-guide", "projection-baseline", "projection-split", "projection-repeat", "projection-baseline-images", "projection-split-images", "projection-baseline-images-fixed", "projection-split-images-fixed", "projection-baseline-images-fixed-reset", "projection-split-images-fixed-reset", "projection-baseline-images-fixed-repeat-reset", "projection-baseline-images-fixed-before-reset", "projection-split-images-fixed-before-reset", "projection-baseline-images-fixed-sync-reset", "projection-split-images-fixed-sync-reset", "projection-baseline-images-fixed-sync", "projection-split-images-fixed-sync", "projection-baseline-images-fixed-sync-anchored", "projection-split-images-fixed-sync-anchored", "projection-baseline-images-fixed-sync-anchored-audit", "projection-split-images-fixed-sync-anchored-audit", "projection-baseline-images-fixed-sync-feature-anchored", "projection-split-images-fixed-sync-feature-anchored", "projection-split-images-fixed-sync-physical", "projection-split-images-fixed-sync-physical-fg", "projection-split-images-fixed-sync-physical-values", "projection-split-images-fixed-sync-physical-verified", "projection-split-images-fixed-sync-physical-fg-verified", "play"))
config = parser.parse_args()
mixed = config.mode.startswith("mixed")
mapped = config.mode.startswith("mapped")
mapped_exit = config.mode.startswith("mapped-exit")
mapped_hemi = config.mode == "mapped-exit-hemi"
mapped_reflect = config.mode.startswith("mapped-exit-reflect")
mapped_motion = config.mode == "mapped-exit-reflect-motion"
mapped_history = config.mode == "mapped-exit-reflect-history" or mapped_motion
projection = config.mode.startswith("projection-")
accept = config.mode.startswith("accept") or projection
pane_facets = config.mode == "two-pane-facets"
pane_guide = config.mode == "two-pane-guide"
two_pane = config.mode.startswith("two-pane-")
game = (repo/"build/psr-p30"/("baseline" if config.mode=="projection-repeat" else config.mode[len("projection-"):].replace("-reset", "").replace("-repeat", "").replace("-anchored", "").replace("-audit", "").replace("-fg", "").replace("-values", "").replace("-verified", "")) if projection else repo/"build/psr-p25b" if pane_guide else repo/"build/psr-p25-facets" if pane_facets else repo/"build/psr-p25" if two_pane else repo/"build/psr-p24f" if accept else repo/"build/psr-p24e" if mapped_history else repo/"build/psr-p24d" if mapped_reflect else repo/"build/psr-p24c" if mapped_hemi else repo/"build/psr-p24b" if mapped_exit else repo/"build/psr-p24" if mapped else repo/"build/psr-p23c" if mixed else root) / ("run-wedge-" + config.mode)
for name in ("mods", "config", "classes", "temp", "resourcepacks"):
    (game/name).mkdir(parents=True, exist_ok=True)
mods = game/"mods"
pkg_name = "wedge-play.jar" if config.mode == "play" else (
    "wedge-probe.jar" if config.mode in ("prism", "preflight") else f"wedge-probe-{config.mode}.jar")
if mapped_exit:
    pkg_name = "wedge-probe-mapped-motion.jar" if mapped_motion else "wedge-probe-mapped-reflect.jar" if mapped_reflect else "wedge-probe-mapped-hemi.jar" if mapped_hemi else "wedge-probe-mapped-exit.jar"
pkg = game.parent/"wedge-probe-mixed.jar" if mixed else game.parent/pkg_name if mapped else root/pkg_name
if accept or two_pane:
    pkg = game.parent/("wedge-probe-two-pane-guide.jar" if pane_guide else "wedge-probe-two-pane-facets.jar" if pane_facets else "wedge-probe-two-pane.jar" if two_pane else "wedge-probe-accept.jar")
if config.mode == "play":
    # The interactive copy uses the validated P2.2 renderer with the existing wedge Guide.
    # Only the disposable fixture driver needs the audit class for linkage.
    base = repo/"build/p2.2-verify/run/mods/guide-status-smoke-runtime.jar"
    with zipfile.ZipFile(base) as original, zipfile.ZipFile(root/"wedge-probe.jar") as diagnostic, \
            zipfile.ZipFile(pkg,"w",zipfile.ZIP_DEFLATED) as copy:
        for item in original.infolist():
            copy.writestr(item, original.read(item.filename))
        for item in diagnostic.infolist():
            if item.filename.startswith("dev/comfyfluffy/caustica/rt/RtTirAudit"):
                copy.writestr(item,diagnostic.read(item.filename))
shutil.copy2(pkg, mods)
shutil.copy2(fabric_api(NEW), mods)
fixture = repo/"build/p2.2-verify/run"
shutil.copy2(fixture/"config/caustica.toml", game/"config")
options = (fixture/"options.txt").read_text("utf-8")
settings = dict(resourcePacks=json.dumps(["vanilla","file/P2.3a-optics.zip"]),
                incompatibleResourcePacks="[]", enableVsync="false", fullscreen="false",
                pauseOnLostFocus="false", hideGui="true", lang="en_us")
if config.mode == "play":
    settings.update(hideGui="false", lang="zh_cn")
for key,value in settings.items():
    options, count = re.subn(rf"(?m)^{key}:.*$", lambda _: f"{key}:{value}", options)
    if not count:
        options += f"\n{key}:{value}\n"
(game/"options.txt").write_text(options, "utf-8")
origin = old/"psr-e14-motion/run-motion/saves/world"
world = game/"saves/world"
if not (world/"level.dat").exists():
    world.mkdir(parents=True, exist_ok=True)
    shutil.copy2(origin/"level.dat", world)
    for d in ("data","datapacks","players"):
        if (origin/d).is_dir():
            shutil.copytree(origin/d, world/d, ignore=shutil.ignore_patterns("DistantHorizons.sqlite*"))
    for name in ("region","entities","poi"):
        rel = Path("dimensions/minecraft/overworld")/name
        (world/rel).mkdir(parents=True, exist_ok=True)
        for x in (-56,-55,-54):
            for z in (70,71,72):
                region=origin/rel/f"r.{x}.{z}.mca"
                if region.is_file():
                    shutil.copy2(region, world/rel)

def plane(bounds, face):
    return {"from":bounds[:3],"to":bounds[3:],"faces":{face:{"uv":[0,0,16,16],"texture":"#surface"}}}

near = {"textures":{"particle":"block/gray_concrete","surface":"block/gray_concrete"},
        "elements":[plane([0,0,0,9,8,16],"north")]}
def tile(colors):
    img = Image.new("RGB",(32,32))
    for y in range(32):
        for x in range(32):
            high = ((x//4) ^ (y//8)) & 1
            img.putpixel((x,y),colors[high])
    stream=BytesIO()
    img.save(stream,format="PNG")
    return stream.getvalue()

def glass_normal_map(amplitude_x=0.83, amplitude_y=0.31):
    """LabPBR tangent XY, full ambient occlusion channel and flat height."""
    img = Image.new("RGBA", (16,16))
    for y in range(16):
        for x in range(16):
            tangent_x = amplitude_x * math.sin(2*math.pi*(x+0.5)/8)
            tangent_y = amplitude_y * math.cos(2*math.pi*(y+0.5)/8)
            img.putpixel((x,y),(round(127.5*(1+tangent_x)),round(127.5*(1+tangent_y)),255,255))
    stream=BytesIO()
    img.save(stream,format="PNG")
    return stream.getvalue()
version,libs = version_files(NEW)
with zipfile.ZipFile(GAME/"versions"/NEW/(NEW+".jar")) as vanilla:
    formats=json.loads(vanilla.read("version.json"))["pack_version"]
    current_format=[formats["resource_major"],formats["resource_minor"]]
with zipfile.ZipFile(game/"resourcepacks/P2.3a-optics.zip", "w", zipfile.ZIP_DEFLATED) as pack:
    pack.writestr("pack.mcmeta",json.dumps({"pack":{"min_format":current_format,"max_format":current_format,
                                                 "description":"P2.3a finite optical fixture"}}))
    pack.writestr("assets/minecraft/models/block/gray_concrete.json",json.dumps(near))
    pack.writestr("assets/minecraft/textures/block/gray_concrete.png",tile([(32,42,57),(230,174,21)]))
    pack.writestr("assets/minecraft/textures/block/white_concrete.png",tile([(41,52,77),(214,229,240)]))
    if mixed or accept:
        mirror_pack = old/"psr-e22-mixed-albedo/run-stained-verified/resourcepacks/PSR-P0-test-materials.zip"
        with zipfile.ZipFile(mirror_pack) as mirrors:
            texture = "assets/minecraft/textures/block/iron_block_s.png"
            pack.writestr(texture, mirrors.read(texture))
    if mapped:
        pack.writestr("assets/minecraft/textures/block/glass_n.png",glass_normal_map())
    if accept:
        for name,x,y in (("glass",0.21,0.10),("white_stained_glass",0.48,0.23),
                         ("light_gray_stained_glass",0.83,0.31)):
            pack.writestr(f"assets/minecraft/textures/block/{name}_n.png",glass_normal_map(x,y))
api = [*root.glob("fabric-renderer-api-v1-*.jar"), *list((old/"sharc-budget").glob("fabric-api-base-*.jar")),
       *list((old/"sharc-budget").glob("fabric-lifecycle-events-v1-*.jar"))]
folder = Path(__file__).resolve().parent
args = game/"javac.args"
arg_file(args,["-proc:none","-encoding","UTF-8","-classpath",";".join(x.as_posix() for x in [*libs,*api,pkg]),
               "-d",game/"classes",folder/"Replay.java",folder/"CameraHook.java",folder/"FixtureMesh.java"])
subprocess.run([str(JAVA/"javac.exe"),"@"+str(args)],check=True)
with zipfile.ZipFile(mods/"p23a-driver.jar","w",zipfile.ZIP_DEFLATED) as jar:
    jar.writestr("fabric.mod.json",json.dumps({"schemaVersion":1,"id":"p23a_driver","version":"1",
        "environment":"client","entrypoints":{"client":["e8probe.Replay"]},"mixins":["wedge.mixins.json"]}))
    jar.writestr("wedge.mixins.json",json.dumps({"required":True,"minVersion":"0.8","package":"e8probe.mixin",
        "compatibilityLevel":"JAVA_21","client":["CameraHook","FixtureMesh"],"injectors":{"defaultRequire":1}}))
    for file in (game/"classes").rglob("*.class"):
        jar.write(file,file.relative_to(game/"classes").as_posix())

flags=(["-Dwedge.compare=true"] if config.mode == "mixed-control" else ["-Dwedge.mixed=true"]) if mixed else {
    "preflight":["-Dwedge.preflight=true"], "play":["-Dwedge.interactive=true"],
    "mapped":["-Dwedge.mapped=true"], "mapped-exit":["-Dwedge.mapped=true","-Dwedge.mapExit=true"],
    "mapped-exit-round":["-Dwedge.mapped=true","-Dwedge.mapExit=true","-Dwedge.mapExitRound=true"],
    "mapped-exit-bounds":["-Dwedge.mapped=true","-Dwedge.mapExit=true","-Dwedge.mapExitBounds=true"],
    "mapped-exit-hemi":["-Dwedge.mapped=true","-Dwedge.mapExit=true","-Dwedge.mapExitHemi=true"],
    "mapped-exit-reflect":["-Dwedge.mapped=true","-Dwedge.mapExit=true","-Dwedge.mapExitReflect=true"],
    "mapped-exit-reflect-origin":["-Dwedge.mapped=true","-Dwedge.mapExit=true","-Dwedge.mapExitReflect=true","-Dwedge.mapExitReflectOrigin=true"],
    "mapped-exit-reflect-history":["-Dwedge.mapped=true","-Dwedge.mapExit=true","-Dwedge.mapExitReflect=true","-Dwedge.mapExitReflectOrigin=true","-Dwedge.mapHistory=true"],
    "mapped-exit-reflect-motion":["-Dwedge.mapped=true","-Dwedge.mapExit=true","-Dwedge.mapExitReflect=true","-Dwedge.mapHistoryMotion=true"]}.get(config.mode,[])
if two_pane:
    flags = ["-Dwedge.twoPane=true"]
    if pane_guide:
        flags.append("-Dwedge.twoPaneGuide=true")
    if pane_facets:
        flags.append("-Dwedge.twoPaneFacets=true")
if accept:
    flags = ["-Dwedge.mixed=true","-Dwedge.accept=true"]
    if projection:
        flags.append("-Dwedge.projectionCompare=true")
        if "-images" in config.mode:
            flags.append("-Dwedge.projectionImages=true")
        if config.mode.endswith("-reset"):
            flags.append("-Dwedge.projectionReset=true")
        if "-sync" in config.mode:
            flags.append("-Dwedge.projectionSync=true")
        if "-anchored" in config.mode:
            flags.append("-Dwedge.projectionAnchored=true")
        if "-feature-" in config.mode:
            flags.append("-Dwedge.projectionFeature=true")
        if "-physical" in config.mode:
            flags.append("-Dwedge.projectionPhysical=true")
        if "-physical-fg" in config.mode:
            flags.append("-Dwedge.projectionPhysicalFg=true")
    if config.mode.startswith("accept-motion"):
        flags.append("-Dwedge.acceptMotion=true")
arg_file(game/"client.args",["-Xmx8G","-XX:+UseG1GC","-Xss16m","--enable-native-access=ALL-UNNAMED",
    "-Dfile.encoding=UTF-8","-Djava.io.tmpdir="+(game/"temp").as_posix(),*flags,
    "-classpath",";".join(p.as_posix() for p in libs),version["mainClass"],
    "--username","TirProbe","--version","26.3","--gameDir",game,"--assetsDir",GAME/"assets",
    "--assetIndex",version["assetIndex"]["id"],"--accessToken","0",
    "--uuid","ee2bfc8753304ecaa34bd41f81518242","--width","960","--height","544",
    "--graphicsBackend","vulkan","--quickPlaySingleplayer","world"])
print(game)
