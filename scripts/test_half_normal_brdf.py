"""Run production normal-consumer expressions and GGX functions with real FP16 normal values.

A unit normal stored in the half payload can become longer than one. Both raygen
consumers must renormalize it, and cosines rounded outside the physical domain
must not create a GGX pole. Valid-domain behavior retains the existing epsilon.
"""
from pathlib import Path
import re
import subprocess
import tempfile
import sys

root=Path(__file__).resolve().parents[1]
def source_for(relative):
    if '--baseline' in sys.argv:
        return subprocess.check_output(['git','show','HEAD:'+relative],cwd=root,encoding='utf-8')
    return (root/relative).read_text(encoding='utf-8')

math_source=source_for('shaders/world/math.slang')


def function(signature):
    start=math_source.index(signature)
    end=math_source.index('}',start)+1
    return math_source[start:end].replace('public ','')


consumers=[]
for shader in ['world_primary.rgen.slang','world.rgen.slang']:
    text=source_for('shaders/world/'+shader)
    match=re.search(r'float3 n\s*=\s*[^;]*payload\.normal[^;]*;',text)
    if not match:raise RuntimeError('normal-consumer seam missing: '+shader)
    consumers.append(match.group(0))

source=r'''
#include <cmath>
#include <cstdio>
#include <algorithm>
const float PI=3.14159265358979323846f;
float clamp(float x,float lo,float hi){return std::max(lo,std::min(hi,x));}
struct float3 {float x,y,z;float3(float x,float y,float z):x(x),y(y),z(z){};};
float dot(float3 a,float3 b){return a.x*b.x+a.y*b.y+a.z*b.z;}
float length(float3 v){return std::sqrt(dot(v,v));}
float3 normalize(float3 v){float l=length(v);return {v.x/l,v.y/l,v.z/l};}
struct Payload {float3 normal;} payload{{.5751953125f,.818359375f,0.f}};
float3 primary(){ PRIMARY_CONSUMER return n; }
float3 indirect(){ INDIRECT_CONSUMER return n; }
'''.replace('PRIMARY_CONSUMER',consumers[0]).replace('INDIRECT_CONSUMER',consumers[1])+'\n'+function('public float ggxD(')+'\n'+function('public float ggxG1(')+r'''
int main(){
    int failed=0;
    float storedLength=length(payload.normal);
    float alpha=std::sqrt(1.f-1.f/(storedLength*storedLength));
    float invalidPeak=ggxD(storedLength,alpha),validPeak=ggxD(1.f,alpha);
    printf("FP16 decoded normal length=%.9f alpha=%.9f D(overrange)=%.6f D(unit)=%.6f ratio=%.4f\n",
           storedLength,alpha,invalidPeak,validPeak,invalidPeak/validPeak);
    if(std::abs(length(primary())-1.f)>2e-6f){puts("FAIL: primary consumes non-unit half normal");failed++;}
    if(std::abs(length(indirect())-1.f)>2e-6f){puts("FAIL: indirect consumes non-unit half normal");failed++;}
    if(invalidPeak>validPeak*1.00001f){puts("FAIL: overrange cosine creates artificial GGX peak");failed++;}
    for(float a:{.01f,.025f,.1f,.5f,1.f}){
        for(int i=0;i<=1000;i++){
            float n=float(i)/1000.f,a2=a*a,d=n*n*(a2-1.0)+1.0;
            float legacy=a2/(PI*d*d+1.0e-7);
            if(std::abs(ggxD(n,a)-legacy)>1e-5f*std::max(1.f,legacy)){
                printf("FAIL: valid-domain D differs alpha=%g cosine=%g\n",a,n);failed++;break;}
        }
        float g=ggxG1(storedLength,a);
        if(!std::isfinite(g)||g<0||g>1.000001f){puts("FAIL: Smith masking outside [0,1]");failed++;}
    }
    if(failed)return 1;
    puts("production half-normal/GGX regression PASS: unit consumers, physical cosine domain, legacy valid-domain D preserved");
}
'''
with tempfile.TemporaryDirectory(prefix='caustica-half-normal-') as temporary:
    folder=Path(temporary)
    (folder/'fixture.cpp').write_text(source,encoding='utf-8')
    subprocess.run([r'D:\program\mingw64\bin\g++.exe','-O2','-std=c++17',str(folder/'fixture.cpp'),'-o',str(folder/'fixture.exe')],check=True)
    subprocess.run([str(folder/'fixture.exe')],check=True)
