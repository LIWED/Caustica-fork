"""Execute the production camera-routing shader functions with deterministic TLAS adapters.

Tests foreground priority, cutout miss/world fallback, and keeping full sky
shading out of camera guide rays.
This does not substitute for BVH/any-hit/RR/FG acceptance in the actual client.
"""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
shader = (root / 'shaders/world/trace.slang').read_text(encoding='utf-8')
primary = (root / 'shaders/world/world_primary.rgen.slang').read_text(encoding='utf-8')


def function(signature, text=shader):
    start = text.index(signature)
    opening = text.index('{', start)
    depth = 1
    end = opening + 1
    while depth:
        depth += (text[end] == '{') - (text[end] == '}')
        end += 1
    return text[start:end].replace('public ', '')


guide_pass = function('public PathSegment tracePrimary(', primary)
assert 'traceCameraGuide(' in guide_pass and 'traceCameraRadiance(' not in guide_pass, \
    'Pass A must use the guide miss and leave sky radiance to Pass B'

source = r'''
#include <cassert>
#include <cstdio>
#include <cstdint>
using uint = uint32_t;
struct float3 { float x=0, y=0, z=0; };
struct Payload { float hitT=-1; float emission=0; } payload;
constexpr uint CULL_FIRST_PERSON=4, CULL_PRIMARY=2;
bool inBounds=true; float handT=.8f; int handTraces=0, worldGuides=0, worldRadiance=0;
bool nativeAvailable=false;
struct NativeSurfaceHit { float distance=.1f; };
float min(float a, float b) { return a < b ? a : b; }
float max(float a, float b) { return a > b ? a : b; }
bool nativeSurfaceCandidate(float3, float3, float, float, bool, NativeSurfaceHit&) { return nativeAvailable; }
void applyNativeSurfaceHit(NativeSurfaceHit hit, float3) { payload.hitT=hit.distance; }
bool firstPersonPixel() { return inBounds; }
void traceGuide(uint mask, float3, float, float3, float, float, float, bool=true) {
    if (mask==CULL_FIRST_PERSON) { handTraces++;payload.hitT=handT;payload.emission=handT>=0?5:0; }
    else { assert(mask==CULL_PRIMARY);worldGuides++;payload.hitT=.2f;payload.emission=0; }
}
void traceRadiance(uint mask, float3, float, float3, float, bool, float, float) {
    assert(mask==CULL_PRIMARY);worldRadiance++;payload.hitT=.2f;payload.emission=0;
}
'''+ '\n'.join(function(signature) for signature in (
    'public bool traceFirstPerson(', 'public bool traceCameraNativeOnly(',
    'public void traceCameraGuide(', 'public void traceCameraRadiance(')) +r'''

void guide(){ traceCameraGuide({},0,{},10000,.01,.01); }
void radiance(){ traceCameraRadiance({},0,{},10000,true,.01,.01); }
int main() {
    guide();assert(payload.hitT==.8f&&payload.emission==5&&worldGuides==0);
    radiance();assert(payload.hitT==.8f&&payload.emission==5&&worldRadiance==0);
    handT=-1;guide();assert(payload.hitT==.2f&&worldGuides==1);
    radiance();assert(payload.hitT==.2f&&worldRadiance==1);
    inBounds=false;int old=handTraces;guide();radiance();
    assert(handTraces==old&&worldGuides==2&&worldRadiance==2);
    nativeAvailable=true;guide();radiance();
    assert(payload.hitT==.1f&&handTraces==old&&worldGuides==4&&worldRadiance==2);
    puts("production camera routing: guide miss, hand priority, cutout fallback and native surface reuse passed");
}
'''
with tempfile.TemporaryDirectory(prefix='caustica-hand-trace-') as temporary:
    folder = Path(temporary)
    (folder / 'fixture.cpp').write_text(source, encoding='utf-8')
    subprocess.run([r'D:\program\mingw64\bin\g++.exe', '-O2', '-std=c++17',
                    str(folder / 'fixture.cpp'), '-o', str(folder / 'fixture.exe')], check=True)
    subprocess.run([str(folder / 'fixture.exe')], check=True)
