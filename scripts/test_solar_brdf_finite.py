"""Exercise the production solar call-site and GGX functions in IEEE FP32.

--baseline extracts HEAD, rather than a copied legacy formula. The grazing
fixture catches division by a cosine that is multiplied back in afterwards.
This is a numerical regression; in-game attribution is still required to show
which boundary causes the observed solar NaNs and visible flashes.
"""
from pathlib import Path
import re
import subprocess
import sys
import tempfile

root = Path(__file__).resolve().parents[1]


def read(relative):
    if '--baseline' in sys.argv:
        return subprocess.check_output(['git', 'show', 'HEAD:' + relative], cwd=root, encoding='utf-8')
    return (root / relative).read_text(encoding='utf-8')


math = read('shaders/world/math.slang')
raygen = read('shaders/world/world.rgen.slang')


def function(signature):
    start = math.index(signature)
    brace = math.index('{', start)
    depth = 1
    end = brace + 1
    while depth:
        depth += (math[end] == '{') - (math[end] == '}')
        end += 1
    return math[start:end].replace('public ', '')


solar_start = raygen.index('if (max(vis.r, max(vis.g, vis.b)) > 0.0)', raygen.index('// NEE: direct light'))
solar_start = raygen.index('{', solar_start) + 1
solar_end = solar_start + re.search(r'\bL \+= [^;]*;', raygen[solar_start:]).end()
block = raygen[solar_start:solar_end].replace('worldPush.lightRadiance.xyz', 'radiance')
functions = '\n'.join(function(name) for name in ['public float ggxD(', 'public float ggxG1(', 'public float3 fresnelSchlick('])
if 'public float3 directSurfaceBrdfCosine(' in math:
    functions += '\n' + function('public float3 directSurfaceBrdfCosine(')


def fp32(text):
    return re.sub(r'(?<![\w.])(\d+\.\d*(?:[eE][+-]?\d+)?)(?![\w.])', r'\1f', text)


source = r'''
#include <cmath>
#include <cstdio>
#include <algorithm>
#include <cstdint>
#include <limits>
const float PI=3.14159265358979323846f, INV_PI=1.f/PI;
struct float3{
    float x,y,z;
    float3():x(0),y(0),z(0){};
    explicit float3(float s):x(s),y(s),z(s){};
    float3(float x,float y,float z):x(x),y(y),z(z){};
};
float3 operator+(float3 a,float3 b){return {a.x+b.x,a.y+b.y,a.z+b.z};}
float3 operator-(float3 a,float3 b){return {a.x-b.x,a.y-b.y,a.z-b.z};}
float3 operator*(float3 a,float3 b){return {a.x*b.x,a.y*b.y,a.z*b.z};}
float3 operator*(float3 a,float b){return {a.x*b,a.y*b,a.z*b};}
float3 operator*(float a,float3 b){return b*a;}
float3 operator/(float3 a,float b){return {a.x/b,a.y/b,a.z/b};}
float3 operator-(float a,float3 b){return float3(a)-b;}
float3& operator+=(float3& a,float3 b){a=a+b;return a;}
float max(float a,float b){return std::fmax(a,b);}
float clamp(float x,float lo,float hi){return std::fmin(hi,std::fmax(lo,x));}
float dot(float3 a,float3 b){return a.x*b.x+a.y*b.y+a.z*b.z;}
float3 normalize(float3 a){return a/std::sqrt(dot(a,a));}
using std::sqrt;
''' + fp32(functions) + r'''
float3 production(float3 n,float3 v,float3 lightDir,float3 diffAlb,float3 F0,float rough,float3 radiance){
    float ndl=max(0.f,dot(n,lightDir)); bool exactSpecular=rough<=4.0e-4f;
    float3 L,throughput(1.f),vis(1.f);
    SOLAR_BLOCK
    return L;
}
float3 legacy(float3 n,float3 v,float3 wi,float3 diffuse,float3 f0,float rough){
    float ndl=max(0.f,dot(n,wi)),ndv=max(1.e-4f,dot(n,v));
    float3 h=normalize(wi+v);
    float D=ggxD(max(0.f,dot(n,h)),rough),G=ggxG1(ndv,rough)*ggxG1(ndl,rough);
    return (diffuse*INV_PI+(D*G)*fresnelSchlick(max(0.f,dot(v,h)),f0)/(4.f*ndv*ndl))*ndl;
}
bool finite(float3 a){return std::isfinite(a.x)&&std::isfinite(a.y)&&std::isfinite(a.z);}
bool near(float3 a,float3 b){
    return std::abs(a.x-b.x)<=2e-5f*std::max(1.f,std::abs(b.x))
        &&std::abs(a.y-b.y)<=2e-5f*std::max(1.f,std::abs(b.y))
        &&std::abs(a.z-b.z)<=2e-5f*std::max(1.f,std::abs(b.z));
}
int main(){
    int failed=0;
    float3 n(0,1,0),v=normalize(float3(1,1e-4f,0)),wi(-1,1e-43f,0),diffuse(.3f,.5f,.7f),f0(.04f,.04f,.04f);
    for(float radiance:{0.f,1.f,24.f}){
        float3 c=production(n,v,wi,diffuse,f0,.1f,float3(radiance));
        printf("grazing NoL=%g radiance=%g output=(%g,%g,%g) finite=%d\n",dot(n,wi),radiance,c.x,c.y,c.z,finite(c));
        if(!finite(c))failed++;
    }
    // Finite, non-grazing materials must retain the old estimate without HDR clipping.
    for(float a:{.001f,.01f,.1f,.5f,1.f})for(int i=1;i<=99;i++){
        float3 direction=normalize(float3(.25f,float(i)/100.f,-.75f));
        float3 view=normalize(float3(-.5f,.8f,.3f));
        float3 actual=production(n,view,direction,diffuse,f0,a,float3(1.f));
        if(!finite(actual)||!near(actual,legacy(n,view,direction,diffuse,f0,a))){
            printf("FAIL valid-domain alpha=%g sample=%d\n",a,i);failed++;break;
        }
    }
    // Delta reflection belongs to BSDF continuation; diffuse remains well-defined.
    float3 delta=production(n,float3(0,-1,0),float3(0,1,0),diffuse,f0,0.f,float3(1.f));
    if(!finite(delta)||!near(delta,diffuse*INV_PI)){puts("FAIL delta/zero half-vector");failed++;}
    if(failed){printf("solar FP32 regression FAIL: %d cases\n",failed);return 1;}
    puts("production solar FP32 PASS: grazing finite, 495 valid-domain estimates preserved, delta diffuse intact");
}
'''.replace('SOLAR_BLOCK', fp32(block))
with tempfile.TemporaryDirectory(prefix='caustica-solar-brdf-') as temporary:
    folder = Path(temporary)
    (folder / 'fixture.cpp').write_text(source, encoding='utf-8')
    subprocess.run([r'D:\program\mingw64\bin\g++.exe', '-O2', '-std=c++17', '-ffp-contract=off',
                    str(folder / 'fixture.cpp'), '-o', str(folder / 'fixture.exe')], check=True)
    subprocess.run([str(folder / 'fixture.exe')], check=True)
