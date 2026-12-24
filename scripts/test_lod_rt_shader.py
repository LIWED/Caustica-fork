"""Execute actual LOD shader helpers and CH/AH branches through Slang's CPU backend.

BDA reads and ray builtins are redirected to fixtures; traversal is not simulated.
Expected colors, masks, water transmission and section ownership are independent
oracles. Production source is never edited. This does not replace GPU/game QA.
"""
import ctypes
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import random
import re
import struct
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument("--mutation", choices=("coverage-disabled", "raw-srgb", "water-opaque", "water-farthest", "mask-without-lod", "backface-accepted"))
parser.add_argument("--verify-mutants", action="store_true")
arguments = parser.parse_args()
mutation = arguments.mutation
OUT = ROOT / ("build/lod-rt-shader-checks" + ("-" + mutation if mutation else ""))
OUT.mkdir(parents=True, exist_ok=True)
SDK = Path(os.environ.get("VULKAN_SDK", ""))
if not (SDK / "Bin/slangc.exe").is_file():
    SDK = Path("F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0")
sources = {name: (ROOT / "shaders/world" / name).read_text(encoding="utf-8")
           for name in ("lod.slang", "lod_math.slang", "distant_terrain_math.slang", "lod_surface_payload.slang", "world_common.slang", "anyhit_common.slang",
                        "world.rchit.slang", "world.rahit.slang", "world_shadow.rahit.slang",
                        "trace.slang", "trace_ser.slang")}

if arguments.verify_mutants:
    assert not mutation, "Choose a single mutant or verify all mutants"
    expected={"coverage-disabled":"coverage_top_boundary",
              "raw-srgb":"corner color", "water-opaque":"material_12",
              "water-farthest":"water_keeps_nearest_previous_crossing",
              "mask-without-lod":"masks", "backface-accepted":"recorded_city_"}
    proof={}
    for name,marker in expected.items():
        result=subprocess.run([sys.executable,__file__,"--mutation",name],capture_output=True,text=True)
        assert result.returncode!=0 and "AssertionError:" in result.stderr and marker in result.stderr,(
            name,"mutant must fail its behavioral oracle, not compilation",result.stdout,result.stderr)
        failure=result.stderr.strip().splitlines()[-1]
        proof[name]={"expected_failure":True,"exit_code":result.returncode,"assertion":failure}
    report={"status":"passed","scratch_mutants_rejected":len(proof),"mutants":proof,
            "production_sources":{name:hashlib.sha256(content.encode()).hexdigest() for name,content in sources.items()},
            "production_edited":False}
    (OUT/"mutation-results.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
    print(json.dumps(report,indent=2))
    sys.exit(0)

if not mutation:
    abi_spv, abi_json, abi_asm = (OUT / name for name in ("abi.spv", "abi.json", "abi.spvasm"))
    subprocess.run([str(SDK/"Bin/slangc.exe"),str(ROOT/"src/test/slang/lod_abi_test.slang"),
        "-I",str(ROOT/"shaders/world"),"-target","spirv","-profile","spirv_1_5","-entry","lodAbiTests",
        "-reflection-json",str(abi_json),"-o",str(abi_spv)],check=True)
    subprocess.run([str(SDK/"Bin/spirv-val.exe"),"--target-env","vulkan1.2",str(abi_spv)],check=True)
    subprocess.run([str(SDK/"Bin/spirv-dis.exe"),str(abi_spv),"-o",str(abi_asm)],check=True)
    reflected=json.loads(abi_json.read_text(encoding="utf-8"))
    types={p["name"]:p["type"]["resultType"] for p in reflected["parameters"]
           if p["name"] in ("primitives","geometries","worlds")}
    for name,expected in (("primitives",{"color0":0,"color1":4,"color2":8,"surface":12}),
                          ("geometries",{"primAddr":0,"primitiveCount":8,"flags":12})):
        actual={field["name"]:field["binding"]["offset"] for field in types[name]["fields"]}
        assert actual==expected,(name,actual,expected)
    # LOD is followed by lighting, water and cloud inputs. Check both the
    # contiguous LOD block and the merged host/device offsets explicitly.
    world=types["worlds"]["fields"]
    names=[field["name"] for field in world]
    start=names.index("lodTableAddr")
    assert names[start:start+4]==["lodTableAddr","lodCoverageAddr","lodCoverageOrigin","lodCoverageDims"]
    offsets={field["name"]: field["binding"]["offset"] for field in world}
    assert [offsets[name] for name in names[start:start+4]]==[832,840,848,864]
    for name,offset in {"dynamicLightCount":1040,"waterWaveShape":1044,"hpWaterConfigAddr":1048,
                        "dynamicLights":1056,"cloudShape":1568,"cloudLighting":1600,"cloudShadow":1664}.items():
        assert offsets[name]==offset,(name,offsets[name],offset)
    assembly=abi_asm.read_text(encoding="utf-8")
    for name in ("LodPrimitive","LodGeometry"):
        assert re.search(r"OpDecorate %_runtimearr_"+name+r"_std430 ArrayStride 16",assembly),name


def body(text, marker):
    start = text.index(marker)
    brace = text.index("{", start)
    depth, cursor = 1, brace + 1
    while depth:
        depth += (text[cursor] == "{") - (text[cursor] == "}")
        cursor += 1
    return text[start:cursor]


def declaration(name):
    match = re.search(r"public static const \w+ " + name + r"\s*=.*?;", sources["world_common.slang"])
    assert match, name
    return match.group()


helpers = []
for marker in ("public struct LodGeometry", "public struct LodPrimitive"):
    helpers.append(body(sources["lod.slang"], marker) + ";")
load = body(sources["lod.slang"], "public bool lodLoad(")
load = load.replace("ConstPtr<LodGeometry>(push.lodTableAddr)[instance&IDX_MASK]", "fixtureGeometry")
load = load.replace("ConstPtr<LodPrimitive>(g.primAddr)[primitive]", "fixturePrimitive")
coverage = body(sources["lod.slang"], "public bool lodNearCovered(")
coverage = coverage.replace("ConstPtr<uint>(push.lodCoverageAddr)[word]", "coverageWords[word]")
albedo = body(sources["lod.slang"], "public float3 lodAlbedo(")
ch = body(sources["world.rchit.slang"], "if(isLodInstance(InstanceID()))")
ah_start = sources["world.rahit.slang"].index("    uint instanceKind =")
ah_end = sources["world.rahit.slang"].index("    if (instanceKind != 0u)", ah_start)
ah = sources["world.rahit.slang"][ah_start:ah_end]
shadow_ah_start = sources["world_shadow.rahit.slang"].index("    uint instanceKind =")
shadow_ah_end = sources["world_shadow.rahit.slang"].index("    if (instanceKind != 0u)", shadow_ah_start)
shadow_ah = sources["world_shadow.rahit.slang"][shadow_ah_start:shadow_ah_end]
substitutions = {"worldPush": "fixturePush",
                 "InstanceID()": "fixtureId", "PrimitiveIndex()": "fixturePrimitiveIndex",
                 "RayTCurrent()": "fixtureT", "WorldRayDirection()": "fixtureDirection",
                 "WorldRayOrigin()": "fixtureRayOrigin", "RayFlags()": "fixtureRayFlags",
                 "IgnoreHit()": "fixtureIgnored=true"}
for original, fixture in substitutions.items():
    ch, ah, shadow_ah = ch.replace(original, fixture), ah.replace(original, fixture), shadow_ah.replace(original, fixture)
packed = body(sources["world.rchit.slang"], "void payloadSetPacked(")
dielectric = body(sources["world.rchit.slang"], "void payloadSetDielectric(")
water_tint = re.search(r"(?:public\s+)?static const float WATER_SHADOW_TINT\s*=.*?;", sources["anyhit_common.slang"]).group()
water_tint = water_tint.replace("public ", "", 1)
mask = body(sources["trace.slang"], "public uint worldTraceMask(")
payload = body(sources["world_common.slang"], "public struct Payload") + ";"
shadow_payload = body(sources["world_common.slang"], "public struct ShadowPayload") + ";"
constants = "\n".join(declaration(name) for name in (
    "WATER_INTERFACE_SHADOW_TINT", "IDX_MASK", "PAYLOAD_LOD", "PAYLOAD_RAIN_QUERY", "ENTITY_BIT", "PARTICLE_BIT", "MATERIAL_OPAQUE", "MATERIAL_WATER",
    "MATERIAL_DIELECTRIC", "PAYLOAD_EMISSION_SOURCE_SHIFT", "PAYLOAD_PARALLAX_SHADOW_SHIFT",
    "PAYLOAD_DIELECTRIC_ENTERING", "EMISSION_SOURCE_NONE", "EMISSION_SOURCE_UNIFORM"))
constants += "\n" + "\n".join(re.findall(r"public static const uint CULL_\w+\s*=.*?;", sources["trace.slang"]))
harness = """
import lod_math;
RWStructuredBuffer<float4> results;
StructuredBuffer<uint4> cases;
StructuredBuffer<uint> coverageWords;
public struct WorldPush { uint64_t lodTableAddr; uint64_t lodCoverageAddr; float4 lodCoverageOrigin; int4 lodCoverageDims; };
""" + payload + "\n" + shadow_payload + "\n" + constants + "\n" + "\n".join(helpers) + """
static WorldPush fixturePush;
static LodGeometry fixtureGeometry;
static LodPrimitive fixturePrimitive;
static uint fixtureId, fixturePrimitiveIndex, fixtureRayFlags;
static float fixtureT;
static float3 fixtureRayOrigin, fixtureDirection;
static bool fixtureIgnored;
static const uint RAY_FLAG_SKIP_CLOSEST_HIT_SHADER=8u;

""" + water_tint + "\n" + body(sources["world_common.slang"], "public uint packHalf2(") + "\n" + \
    body(sources["world_common.slang"], "public float2 unpackHalf2(") + "\n" + \
    body(sources["distant_terrain_math.slang"], "public float3 distantSrgbToLinear(") + "\n" + \
    body(sources["lod_surface_payload.slang"], "public float3 lodSurfaceAlbedo(") + "\n" + \
    body(sources["lod_surface_payload.slang"], "public void fillLodSurfacePayload(") + "\n" + \
    load + "\n" + coverage + "\n" + albedo + "\n" + packed + "\n" + dielectric + "\n" + mask + """
void actualClosest(inout Payload payload, float2 attribs) {
""" + ch + """
}
void actualAny(inout Payload payload, float3 bary, uint pid) {
""" + ah + """
}
void actualShadowAny(inout ShadowPayload payload, float3 bary, uint pid) {
""" + shadow_ah + """
}
[shader("compute")]
[numthreads(1,1,1)]
void lodTests(uint3 tid:SV_DispatchThreadID) {
    uint i=tid.x;
    uint4 a=cases[i*9],b=cases[i*9+1],c=cases[i*9+2],d=cases[i*9+3];
    uint4 e=cases[i*9+4],f=cases[i*9+5],g=cases[i*9+6],h=cases[i*9+7],j=cases[i*9+8];
    fixturePrimitive.color0=a.x;fixturePrimitive.color1=a.y;fixturePrimitive.color2=a.z;fixturePrimitive.surface=a.w;
    fixturePush.lodTableAddr=g.w;fixturePush.lodCoverageAddr=d.w;
    fixturePush.lodCoverageOrigin=float4(asfloat(f.xyz),0);fixturePush.lodCoverageDims=int4(e);
    fixtureGeometry.primAddr=j.z;fixtureGeometry.primitiveCount=j.y;fixtureGeometry.flags=0;
    fixtureId=g.x;fixtureRayFlags=g.y;fixturePrimitiveIndex=j.x;
    fixtureDirection=asfloat(d.xyz);fixtureT=asfloat(c.w);
    float3 hit=asfloat(c.xyz);fixtureRayOrigin=hit-fixtureDirection*fixtureT;
    float3 bary=asfloat(b.xyz);
    Payload closest=(Payload)0;
    actualClosest(closest,bary.yz);
    float2 rm=unpackHalf2(closest.roughMetal),es=unpackHalf2(closest.emissionSss),it=unpackHalf2(closest.iorTransmission);
    results[i*7]=float4(float3(closest.albedo),closest.hitT);
    results[i*7+1]=float4(float3(closest.normal),asfloat(closest.flags));
    results[i*7+2]=float4(rm,es);
    results[i*7+3]=float4(it,float(closest.f0.x),float(closest.motionPrev.x));
    fixtureIgnored=false;
    float3 outward=lodFaceNormal(a.w&7u);
    bool isRain=(b.w&(1u<<24u))!=0u;
    bool isShadow=(g.y&RAY_FLAG_SKIP_CLOSEST_HIT_SHADER)!=0u;
    if(!isRain && isShadow){
        ShadowPayload shadow=(ShadowPayload)0;
        shadow.transmittance=half3(asfloat(h.xyz));
        shadow.missed=0.0h;
        shadow.waterHitT=asfloat(h.w);
        actualShadowAny(shadow,bary,j.x);
        results[i*7+4]=float4(float3(shadow.transmittance),shadow.waterHitT);
        results[i*7+5]=float4(float(fixtureIgnored),float(lodCoverageIndex(hit,outward,asfloat(f.xyz),int3(e.xyz))),
            float(lodNearCovered(fixturePush,hit,outward)),1.0);
    }else{
        Payload radOrRain=(Payload)0;
        radOrRain.albedo=half3(asfloat(h.xyz));
        radOrRain.hitT=asfloat(h.w);
        radOrRain.flags=b.w;
        actualAny(radOrRain,bary,j.x);
        results[i*7+4]=float4(float3(radOrRain.albedo),radOrRain.hitT);
        results[i*7+5]=float4(float(fixtureIgnored),float(lodCoverageIndex(hit,outward,asfloat(f.xyz),int3(e.xyz))),
            float(lodNearCovered(fixturePush,hit,outward)),float(radOrRain.flags));
    }
    results[i*7+6]=float4(worldTraceMask(1u),worldTraceMask(2u),worldTraceMask(4u),worldTraceMask(5u));
    if (worldTraceMask(1u,false)!=1u || worldTraceMask(2u,false)!=2u || worldTraceMask(CULL_RAIN)!=CULL_RAIN)
        results[i*7+6]=float4(-1);
}
"""
shader, cpp, dll = (OUT / name for name in ("actual_lod_branches.slang", "actual_lod_branches.cpp", "actual_lod_branches.dll"))
# The SDK CPU C++ prelude lacks half-vector multiplication. Promote only half3
# lanes/casts in this harness; packed f16 material lanes still use production
# packHalf2/unpackHalf2. This validates routing/math, not GPU FP16 rounding.
harness = re.sub(r"\bhalf3\b", "float3", harness)
if mutation=="coverage-disabled":
    assert "if(lodNearCovered(fixturePush," in harness
    harness=harness.replace("if(lodNearCovered(fixturePush,","if(false&&lodNearCovered(fixturePush,",1)
elif mutation=="raw-srgb":
    for corner in range(3):
        original=f"lodSurfaceAlbedo(lodSrgb(p.color{corner}),material)"
        assert original in harness
        harness=harness.replace(original,f"lodSrgb(p.color{corner})")
elif mutation=="water-opaque":
    assert "lodMaterial(prim.surface)==12u" in harness
    harness=harness.replace("lodMaterial(prim.surface)==12u","false",1)
elif mutation=="water-farthest":
    assert "min(payload.waterHitT,fixtureT)" in harness
    harness=harness.replace("min(payload.waterHitT,fixtureT)","max(payload.waterHitT,fixtureT)",1)
elif mutation=="mask-without-lod":
    assert "mask | CULL_LOD" in harness
    harness=harness.replace("mask | CULL_LOD","mask",1)
elif mutation=="backface-accepted":
    guard=body(harness,"if(lodMaterial(prim.surface)!=12u")
    assert "dot(outward,fixtureDirection)>0.0" in guard and "fixtureIgnored=true;return;" in guard
    harness=harness.replace(guard,"",1)
shader.write_text(harness, encoding="utf-8")
subprocess.run([str(SDK / "Bin/slangc.exe"), str(shader), "-I", str(ROOT / "shaders/world"),
                "-target", "cpp", "-o", str(cpp)], check=True)
subprocess.run(["D:/program/mingw64/bin/g++.exe", "-std=c++17", "-O2", "-shared", "-static-libgcc",
                "-static-libstdc++", str(cpp), "-o", str(dll)], check=True)


def bits(value):
    return struct.unpack("I", struct.pack("f", value))[0]


def linear(value):
    value /= 255.0
    return value / 12.92 if value < 0.04045 else ((value + 0.055) / 1.055) ** 2.4


def color(r, g, b, alpha=255):
    return r | (g << 8) | (b << 16) | (alpha << 24)


normals = [(0,-1,0),(0,1,0),(0,0,-1),(0,0,1),(-1,0,0),(1,0,0)]
records, scenarios = [], []
coverage_words = [0x80000001, 1, 0, 0]


def add(name, face=1, material=2, colors=None, bary=(.2,.3,.5), hit=(8,16,8),
        direction=(0,-1,0), shadow=False, dims=(0,0,0,0), origin=(0,0,0),
        covered=False, coverage_addr=0, rain=False, initial=(1,1,1), initial_t=-1,
        count=1, primitive=0, table=1, prim_addr=1, t=12):
    colors = colors or (color(40,200,50), color(120,65,25), color(80,150,120))
    records.extend([(*colors, face | (material << 8)), (*map(bits,bary), (1 << 24) if rain else 1),
        (*map(bits,hit), bits(t)), (*map(bits,direction),coverage_addr), dims,
        (*map(bits,origin),0), (0xC00000,8 if shadow else 0,0,table),
        (*map(bits,initial),bits(initial_t)), (primitive,count,prim_addr,0)])
    scenarios.append(dict(name=name,face=face,material=material,colors=colors,bary=bary,hit=hit,
        direction=direction,shadow=shadow,covered=covered,rain=rain,initial=initial,
        initial_t=initial_t,loaded=bool(table and prim_addr and primitive<count),
        t=struct.unpack("f",struct.pack("f",t))[0]))


for face, normal in enumerate(normals):
    for material in (0,2,4,6,12,15):
        for sign in (-1,1):
            add(f"face_{face}_material_{material}_side_{sign}",face,material,
                direction=tuple(sign*n for n in normal),shadow=True)
add("coverage_top_boundary",hit=(8,16,8),dims=(1,1,1,1),coverage_addr=1,covered=True)
add("coverage_negative_boundary",face=5,hit=(0,-8,-8),origin=(-16,-16,-16),dims=(1,1,1,1),coverage_addr=1,covered=True)
add("coverage_world_rebase",hit=(-503,21,-495),origin=(-511,5,-503),dims=(1,1,1,1),coverage_addr=1,covered=True)
add("uncovered_neighbor",face=1,hit=(24,16,8),dims=(2,1,1,1),coverage_addr=1)
add("word31_signed_bit",hit=(504,16,8),dims=(33,1,1,2),coverage_addr=1,covered=True)
add("word32_next_word",hit=(520,16,8),dims=(33,1,1,2),coverage_addr=1,covered=True)
add("word_count_guard",hit=(520,16,8),dims=(33,1,1,1),coverage_addr=1)
add("upper_boundary_outside",face=4,hit=(16,8,8),dims=(1,1,1,1),coverage_addr=1)
add("lower_boundary_outside",face=5,hit=(0,8,8),dims=(1,1,1,1),coverage_addr=1)
add("covered_water_does_not_tint",material=12,shadow=True,dims=(1,1,1,1),coverage_addr=1,covered=True)
add("rain_query_ignores_water_without_touching_payload",material=12,shadow=True,rain=True)
add("water_keeps_nearest_previous_crossing",material=12,shadow=True,initial_t=3)
add("water_moves_farther_previous_crossing",material=12,shadow=True,initial_t=90)
add("water_opaque_alpha_remains_water",material=12,shadow=True,colors=(color(20,100,200),)*3)
add("water_zero_alpha_still_classified_water",material=12,shadow=True,colors=(color(20,100,200,0),)*3)
for kwargs in (dict(table=0),dict(prim_addr=0),dict(count=0),dict(primitive=1)):
    add("invalid_geometry_"+str(kwargs),**kwargs)
rng=random.Random(20261030)
for i in range(128):
    rgb=tuple(color(*(rng.randrange(256) for _ in range(3))) for _ in range(3))
    first,second=rng.random(),rng.random()
    if first+second>1:first,second=1-first,1-second
    add(f"gradient_{i}",colors=rgb,bary=(1-first-second,first,second),material=12 if i&1 else 2,shadow=bool(i&1))

# The retained DH mesh is an open column surface, not a closed volume. Native
# BLAZE renders it with backface culling. Replay captured city rays at the AH
# seam, then cover both sides of all six faces and the deliberate water exception.
facing_path=ROOT/"src/test/resources/dh-facing/actual-cases.json"
facing=json.loads(facing_path.read_text(encoding="utf-8"))
assert facing["schema"]==1 and len(facing["cameraCases"])>=3 and len(facing["faceQuads"])==6


def unpack_facing(case):
    quad=bytes.fromhex(case["quadHex"])
    assert len(quad)==64
    if "quadSha256" in case:
        assert hashlib.sha256(quad).hexdigest()==case["quadSha256"]
    positions,colors=[],[]
    for vertex in range(4):
        offset=vertex*16
        assert quad[offset+12]==case["material"] and quad[offset+13]==case["face"]
        x,y,z,meta=struct.unpack_from("<4H",quad,offset)
        micro=lambda value: .01 if value==1 else -.01 if value==3 else 0
        positions.append((x+micro((meta>>8)&3)+case["base"][0],
                          y+case["base"][1],z+micro((meta>>12)&3)+case["base"][2]))
        rgba=list(quad[offset+8:offset+12])
        rgba[:3]=[max(0,min(255,int(channel/case["shade"]+.5))) for channel in rgba[:3]]
        colors.append(sum(channel<<(8*i) for i,channel in enumerate(rgba)))
    for triangle in ((0,1,2),(2,3,0)):
        a,b,c=(positions[index] for index in triangle)
        ab=[b[i]-a[i] for i in range(3)];ac=[c[i]-a[i] for i in range(3)]
        cross=(ab[1]*ac[2]-ab[2]*ac[1],ab[2]*ac[0]-ab[0]*ac[2],ab[0]*ac[1]-ab[1]*ac[0])
        length=math.sqrt(sum(v*v for v in cross))
        assert length>0 and sum(v*n for v,n in zip(cross,normals[case["face"]]))/length>.9999
    return positions,colors


for case in facing["cameraCases"]:
    positions,colors=unpack_facing(case)
    corners=(0,1,2) if case["triangle"]==0 else (2,3,0)
    normal=normals[case["face"]]
    assert sum(a*b for a,b in zip(case["direction"],normal))>0
    assert all(abs(a+d*case["t"]-h)<1e-5 for a,d,h in zip(case["camera"],case["direction"],case["hit"]))
    add(case["name"],face=case["face"],material=case["material"],
        colors=tuple(colors[index] for index in corners),hit=tuple(case["hit"]),
        direction=tuple(case["direction"]),t=case["t"])
for case in facing["faceQuads"]:
    positions,colors=unpack_facing(case)
    hit=tuple(sum(p[axis] for p in positions[:3])/3 for axis in range(3))
    for side in (-1,1):
        direction=tuple(side*n for n in normals[case["face"]])
        add(f"native_face_{case['face']}_side_{side}",face=case["face"],material=case["material"],
            colors=tuple(colors[:3]),hit=hit,direction=direction)
        add(f"water_face_{case['face']}_side_{side}",face=case["face"],material=12,
            colors=tuple(colors[:3]),hit=hit,direction=direction)


class F4(ctypes.Structure):
    _fields_=[(axis,ctypes.c_float) for axis in "xyzw"]


class U4(ctypes.Structure):
    _fields_=[(axis,ctypes.c_uint32) for axis in "xyzw"]


class Dispatch(ctypes.Structure):
    _fields_=[("start",ctypes.c_uint32*3),("end",ctypes.c_uint32*3)]


class Globals(ctypes.Structure):
    _fields_=[("results",ctypes.POINTER(F4)),("nr",ctypes.c_size_t),
              ("cases",ctypes.POINTER(U4)),("nc",ctypes.c_size_t),
              ("coverageWords",ctypes.POINTER(ctypes.c_uint32)),("nw",ctypes.c_size_t)]


inputs=(U4*len(records))(*(U4(*row) for row in records))
outputs=(F4*(len(scenarios)*7))()
words=(ctypes.c_uint32*len(coverage_words))(*coverage_words)
globals_=Globals(outputs,len(outputs),inputs,len(inputs),words,len(words))
dispatch=Dispatch((0,0,0),(len(scenarios),1,1))
entry=ctypes.CDLL(str(dll)).lodTests
entry.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
entry(ctypes.byref(dispatch),None,ctypes.byref(globals_))


def approx(actual,expected,label,tolerance=.001):
    assert all(math.isfinite(v) for v in actual),(label,"nonfinite",actual)
    assert all(abs(a-b)<=tolerance for a,b in zip(actual,expected)),(label,actual,expected)


for i,s in enumerate(scenarios):
    rows=outputs[i*7:i*7+7]
    # Water carries raw biome tint. Opaque vertices use linear radiance.
    decode = (lambda value: value/255.0) if s["material"] == 12 else linear
    rgb=[sum(decode((packed>>(8*channel))&255)*weight for packed,weight in zip(s["colors"],s["bary"])) for channel in range(3)]
    actual_ignored=bool(rows[5].x)
    backside=sum(a*b for a,b in zip(s["direction"],normals[s["face"]]))>0
    expected_ignored=(not s["loaded"] or s["covered"] or s["rain"]
                      or (s["material"]==12 and s["shadow"])
                      or (backside and not s["shadow"] and s["material"]!=12))
    assert actual_ignored==expected_ignored,(s["name"],"any-hit acceptance",actual_ignored,expected_ignored)
    assert bool(rows[5].z)==s["covered"],(s["name"],"near coverage",rows[5].z)
    approx(tuple(getattr(rows[6],a) for a in "xyzw"),(25,10,4,29),s["name"]+" masks",0)
    if s["loaded"]:
        approx(tuple(getattr(rows[0],a) for a in "xyz"),rgb,s["name"]+" corner color")
        assert rows[0].w==s["t"],(s["name"],"hit distance")
        normal=normals[s["face"]]
        entering=sum(a*b for a,b in zip(s["direction"],normal))<0
        expected_normal=normal if entering else tuple(-v for v in normal)
        approx(tuple(getattr(rows[1],a) for a in "xyz"),expected_normal,s["name"]+" normal",0)
        flags=struct.unpack("I",struct.pack("f",rows[1].w))[0]
        assert (flags & (1 << 27)) != 0, (s["name"], "LOD source flag lost")
        assert (flags&3)==(1 if s["material"]==12 else 0),(s["name"],"material model",flags)
        assert bool(flags&8)==(s["material"]==12 and entering),(s["name"],"water entering",flags)
        if s["material"]==12:
            approx((rows[2].x,rows[2].y,rows[3].x,rows[3].y),(.0064,0,1.333,1),s["name"]+" water parameters")
        if s["material"] not in (6,15):
            assert rows[2].z==0,(s["name"],"non-emitter bright source became emission")
    else:
        assert rows[0].w<0,(s["name"],"invalid geometry should not fabricate a hit")
    water_tint=s["loaded"] and not s["covered"] and not s["rain"] and s["shadow"] and s["material"]==12
    expected_rgb=[a*(.5+.5*b) for a,b in zip(s["initial"],rgb)] if water_tint else s["initial"]
    expected_t=(s["t"] if s["initial_t"]<0 else min(s["initial_t"],s["t"])) if water_tint else s["initial_t"]
    approx(tuple(getattr(rows[4],a) for a in "xyzw"),(*expected_rgb,expected_t),s["name"]+" water shadow")
    assert int(rows[5].w)==((1<<24) if s["rain"] else 1),(s["name"],"any-hit changed visibility sentinel")

# Exact call sites matter: first-person-only and rain queries intentionally omit LOD.
assert "HitObject::TraceRay(topLevelAS, RAY_FLAG_NONE, worldTraceMask(cullMask, includeDistant)" in sources["trace_ser.slang"]
assert sources["trace.slang"].count("worldTraceMask(cullMask, includeDistant)")==2
assert "worldTraceMask(CULL_SECONDARY), SBT_SHADOW" in sources["trace.slang"]
assert "CULL_RAIN, SBT_RADIANCE" in sources["trace.slang"]
overlay=(ROOT/"shaders/overlay/block_outline.frag").read_text(encoding="utf-8")
assert "const uint CULL_PRIMARY = 0x02u" in overlay
assert "CULL_PRIMARY, pc.camOffset" in overlay
for name,content in sources.items():
    assert (ROOT/"shaders/world"/name).read_text(encoding="utf-8")==content,(name,"source changed; rerun")
report={"status":"passed","cases":len(scenarios),"gradient_cases":128,
        "captured_camera_cases":len(facing["cameraCases"]),"native_facing_cases":12,"water_facing_cases":12,
        "facing_fixture_sha256":hashlib.sha256(facing_path.read_bytes()).hexdigest(),
        "reflection_abi_and_spirv_validation":not bool(mutation),
        "production_sources":{name:hashlib.sha256(content.encode()).hexdigest() for name,content in sources.items()},
        "cpu_half3_promoted_to_float3":True,
        "scope":"actual Slang LOD helpers and CH/AH branches; BDA/builtins are fixtures; GPU traversal, FP16 vector rounding and game visuals unverified"}
(OUT/"results.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
print(json.dumps(report,indent=2))
