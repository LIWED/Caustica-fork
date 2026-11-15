"""Replay actual CH flags -> guide ownership -> native-DH depth choice.

The complete writeGuides and distantVisible bodies are executed by Slang's CPU
backend. Inputs describe two overlapping surfaces, with only the rear surface
resident in the partial RT scene. This does not simulate a complete game frame.
"""
import argparse
import contextlib
import ctypes
import hashlib
import io
import json
import os
from pathlib import Path
import re
import runpy
import struct
import subprocess
import sys

parser = argparse.ArgumentParser()
parser.add_argument('--source', default=str(Path(__file__).resolve().parents[1]))
parser.add_argument('--mutation', choices=['protect-all-lod', 'lose-origin', 'unprotect-water'])
args = parser.parse_args()
source = Path(args.source).resolve()
out = source / 'build' / ('dh-lod-ownership-checks' + ('-' + args.mutation if args.mutation else ''))
out.mkdir(parents=True, exist_ok=True)
sdk = Path(os.environ.get('VULKAN_SDK', r'F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0'))
if not (sdk/'Bin/slangc.exe').is_file():
    sdk = Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
os.environ['VULKAN_SDK'] = str(sdk)

def body(text, signature):
    start = text.index(signature)
    brace = text.index('{', start)
    depth, end = 1, brace + 1
    while depth:
        depth += (text[end] == '{') - (text[end] == '}')
        end += 1
    return text[start:end]

# Obtain the flags written by the actual LOD closest-hit implementation, rather
# than inventing an origin bit in the fixture. Existing shader checks run too.
test = source / 'scripts/test_lod_rt_shader.py'
saved = sys.argv
sys.argv = [str(test)]
try:
    with contextlib.redirect_stdout(io.StringIO()):
        closest = runpy.run_path(str(test), run_name='__main__')
finally:
    sys.argv = saved

def hit_flags(material):
    index = next(i for i, item in enumerate(closest['scenarios'])
                 if item['loaded'] and item['material'] == material)
    value = closest['outputs'][index * 7 + 1].w
    if 'asfloat(closest.flags)' in closest['harness']:
        return struct.unpack('<I', struct.pack('<f', value))[0]
    return int(value)

lod_flag = 1 << 27
opaque = hit_flags(2)
water = hit_flags(12)
near = opaque & ~lod_flag
hand = near | (1 << 25)

# Reuse the independent existing guide runner's declarations and real function
# extraction; stop before it compiles/runs its own invocation.
guide_test = source / 'scripts/test_dh_protection.py'
prefix = guide_test.read_text(encoding='utf-8').split('SLANG, CPP, DLL =', 1)[0]
namespace = {'__file__': str(guide_test), '__name__': 'ownership_setup'}
exec(compile(prefix, str(guide_test), 'exec'), namespace)
harness = namespace['harness']
guide_source = (source / 'shaders/world/guides.slang').read_text(encoding='utf-8')
common = (source / 'shaders/world/world_common.slang').read_text(encoding='utf-8')
math_source = (source / 'shaders/world/distant_terrain_math.slang').read_text(encoding='utf-8')
classifier_marker = 'public void capturePrimaryLodSource('
classifier = (body(guide_source, classifier_marker) if classifier_marker in guide_source
              else 'void capturePrimaryLodSource(uint flags) {}')
if classifier_marker in guide_source:
    primary=(source/'shaders/world/world_primary.rgen.slang').read_text(encoding='utf-8')
    trace=body(primary,'public PathSegment tracePrimary(')
    capture=trace.index('capturePrimaryLodSource(payload.flags)')
    assert max(trace.index('traceCameraGuide('),trace.index('traceCameraRadiance(')) < capture < trace.index('bool firstPerson ='), 'First-hit origin must be captured before other probes'
declarations = []
for name, fallback in [('PAYLOAD_LOD', 1 << 27), ('PAYLOAD_FIRST_PERSON', 1 << 25),
                       ('PAYLOAD_MATERIAL_MASK', 3), ('MATERIAL_OPAQUE', 0), ('MATERIAL_WATER', 1)]:
    match = re.search(r'public static const uint ' + name + r'\s*=.*?;', common)
    declarations.append(match.group() if match else 'static const uint %s=%du;' % (name, fallback))
setup = '\n'.join(declarations) + '\nstatic bool gv_primaryOpaqueLod=false;\n' + classifier + '\n' + body(math_source, 'public bool distantVisible(') + '\n' + body(math_source, 'public bool distantVisibleWithInterface(') + '\n'
# The guide test may already declare the new source state; keep one declaration.
harness = harness.replace('static bool gv_primaryOpaqueLod;\n', '')
harness = harness.replace('static bool gv_primaryOpaqueLod = false;\n', '')
harness = harness.replace('static bool gv_primaryOpaqueLod=false;\n', '')
insertion = harness.index('public void writeGuides(')
harness = harness[:insertion] + setup + harness[insertion:]
harness = harness.replace('worldPush.flags = uint(first.w);',
                          'worldPush.flags = uint(first.w);\n    capturePrimaryLodSource(asuint(ordinaryNormal.w));')
harness = harness.replace('gv_rough = ordinaryNormal.w;', 'gv_rough = 0.5;')
old_output = 'results[i * 5] = float4(capturedProtection.w, capturedDepth, capturedSpecAlbedo.x, capturedNormal.z);'
assert old_output in harness
harness = harness.replace(old_output,
    'bool nativeFront = distantVisibleWithInterface(capturedDepth,length(ordinaryHit.xyz),0.001,float3(0,0,-previousHit.w),1.0,capturedProtection);\n'
    '    results[i * 5] = float4(any(capturedProtection.xyz != float3(0.0)) || capturedProtection.w > 0.5 ? 1.0 : 0.0,float(nativeFront),float(gv_primaryOpaqueLod),capturedDepth);')
if args.mutation == 'protect-all-lod':
    assert '&& !gv_primaryOpaqueLod' in harness or '&&!gv_primaryOpaqueLod' in harness
    harness = harness.replace('&& !gv_primaryOpaqueLod', '').replace('&&!gv_primaryOpaqueLod', '')
elif args.mutation == 'lose-origin':
    harness = harness.replace('capturePrimaryLodSource(asuint(ordinaryNormal.w));', 'gv_primaryOpaqueLod=false;')
elif args.mutation == 'unprotect-water':
    harness = harness.replace('capturePrimaryLodSource(asuint(ordinaryNormal.w));',
                              'capturePrimaryLodSource(asuint(ordinaryNormal.w)); gv_primaryOpaqueLod=(asuint(ordinaryNormal.w)&PAYLOAD_LOD)!=0u;')
slang, cpp, dll = (out / name for name in ['ownership.slang', 'ownership.cpp', 'ownership.dll'])
slang.write_text(harness, encoding='utf-8')
subprocess.run([str(sdk/'Bin/slangc.exe'), str(slang), '-target', 'cpp', '-o', str(cpp)], check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe', '-std=c++17', '-O2', '-shared', '-static-libgcc', '-static-libstdc++', str(cpp), '-o', str(dll)], check=True)

cases = [
    ('rear_rt_lod_200_front_native_100', opaque, (0,1,0), 200, 100, 0, True),
    ('near_rt_20_native_100', near, (0,1,0), 20, 100, 1, False),
    ('hand_04_native_02', hand, (0,0,1), .4, .2, 1, False),
    ('near_water_transmits_to_200_native_100', near|1, (0,1,0), 200, 100, 1, False),
    ('lod_water_transmits_to_200_native_100', water, (0,1,0), 200, 100, 1, False),
    ('rt_lod_100_native_200', opaque, (0,1,0), 100, 200, 0, False),
    ('coincident_lod_100', opaque, (0,1,0), 100, 100, 0, False),
    ('sky_native_100', 0, (0,0,0), 1e6, 100, 0, True),
    ('lod_tag_cannot_unprotect_first_person', opaque|(1<<25), (0,1,0), 20, 10, 1, False),
]
class F4(ctypes.Structure):
    _fields_=[(name,ctypes.c_float) for name in 'xyzw']
class Dispatch(ctypes.Structure):
    _fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):
    _fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
records=[]
for name,flags,normal,distance,front,protected,visible in cases:
    encoded=struct.unpack('<f',struct.pack('<I',flags))[0]
    records.extend([(*normal,1<<13),(0,0,-distance,0),(*normal,encoded),(0,0,-distance,front)])
inputs=(F4*len(records))(*(F4(*row) for row in records))
output=(F4*(len(cases)*5))()
state=Globals(output,len(output),inputs,len(inputs))
dispatch=Dispatch((0,0,0),(len(cases),1,1))
entry=ctypes.CDLL(str(dll)).dhProtectionTests
entry.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)]
entry(ctypes.byref(dispatch),None,ctypes.byref(state))
results=[{'case':case[0],'actualProtection':output[i*5].x,'nativeVisible':bool(output[i*5].y),
          'expectedProtection':case[5],'expectedVisible':case[6]} for i,case in enumerate(cases)]
(out/'results.json').write_text(json.dumps({'source':str(source),'closestHitOpaqueFlags':opaque,'closestHitWaterFlags':water,'cases':results,
    'scope':'actual CH flags -> first-source classification -> complete writeGuides -> actual depth choice; synthetic overlapping surfaces, not full captured frame'},indent=2),encoding='utf-8')
for item in results:
    assert item['actualProtection']==item['expectedProtection'] and item['nativeVisible']==item['expectedVisible'],item
print('OWNERSHIP_REPLAY_PASS cases='+str(len(cases)))
