"""Execute actual CH flags -> complete production Guide -> actual DH visibility."""
from pathlib import Path
import argparse,contextlib,ctypes,io,json,math,os,re,runpy,struct,subprocess,sys
ROOT=Path(__file__).resolve().parents[1]
parser=argparse.ArgumentParser();parser.add_argument('--baseline-source',type=Path);parser.add_argument('--recorded-only',action='store_true');parser.add_argument('--mutation',choices=['ignore-plane','use-transmitted-plane','unprotect-near']);args=parser.parse_args()
PRODUCTION=args.baseline_source.resolve() if args.baseline_source else ROOT
OUT=ROOT/'build'/('dh-interface-plane-checks'+('-baseline' if args.baseline_source else '')+('-'+args.mutation if args.mutation else '')+('-recorded' if args.recorded_only else ''));OUT.mkdir(parents=True,exist_ok=True)
SDK=Path(r'F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0');os.environ['VULKAN_SDK']=str(SDK)
def body(t,s):
 start=t.index(s);brace=t.index('{',start);end=brace+1;depth=1
 while depth:depth+=(t[end]=='{')-(t[end]=='}');end+=1
 return t[start:end]
script=PRODUCTION/'scripts/test_lod_rt_shader.py';saved=sys.argv;sys.argv=[str(script)]
try:
 with contextlib.redirect_stdout(io.StringIO()):ch=runpy.run_path(str(script),run_name='__main__')
finally:sys.argv=saved
def chflags(material):
 i=next(i for i,s in enumerate(ch['scenarios']) if s['loaded'] and s['material']==material)
 return struct.unpack('<I',struct.pack('<f',ch['outputs'][i*7+1].w))[0]
opaque=chflags(2);water=chflags(12);near=opaque&~(1<<27);nearwater=water&~(1<<27);hand=near|(1<<25)
guides=(PRODUCTION/'shaders/world/guides.slang').read_text(encoding='utf-8');common=(PRODUCTION/'shaders/world/world_common.slang').read_text(encoding='utf-8');core=(PRODUCTION/'shaders/world/world_core.slang').read_text(encoding='utf-8');maths=(PRODUCTION/'shaders/world/distant_terrain_math.slang').read_text(encoding='utf-8')
function=body(guides,'public void writeGuides(')
vector='RWTexture2D<float4> gPrimaryProtection' in core
images={'gNormal':'capturedNormal','gAlbedo':'capturedAlbedo','gDepth':'capturedDepth','gMotion':'capturedMotion','gSpecAlbedo':'capturedSpecAlbedo','gSpecMotion':'capturedSpecMotion','gPrimaryProtection':('capturedInterface' if vector else 'capturedLegacyProtection')}
for image,var in images.items():
 function,count=re.subn(r'\b'+image+r'\s*\[\s*pix\s*\]',var,function);assert count==1,(image,count)
constant_names=['PAYLOAD_LOD','PAYLOAD_FIRST_PERSON','PAYLOAD_MATERIAL_MASK','MATERIAL_OPAQUE','MATERIAL_WATER']
if 'PAYLOAD_NATIVE_SURFACE' in guides:constant_names.append('PAYLOAD_NATIVE_SURFACE')
constants='\n'.join(re.search(r'public static const uint '+name+r'\s*=.*?;',common).group() for name in constant_names)
sky=re.search(r'public static const float3 SKY_SPEC_ALBEDO\s*=\s*[^;]+;',core).group()
harness=r"""
RWStructuredBuffer<float4> results;StructuredBuffer<float4> cases;
struct SpecSurface {float3 normal;float3 camRel;float3 biasNormal;};
struct TestWorldPush {float4x4 curViewProj;float4x4 prevViewProj;float3 camDelta;uint flags;};
static TestWorldPush worldPush;static SpecSurface gv_spec;
static bool gv_primaryOpaqueLod=false;static bool gv_primaryWaterLod=false;
static bool gv_primaryNativeSurface=false;
static float3 gv_hitCamRel,gv_previousHitCamRel,gv_normal,gv_albedo,gv_motionObjDisp;
static float gv_rough;static bool gv_motionUseRefracted;
static float4 capturedNormal,capturedAlbedo,capturedSpecAlbedo,capturedInterface;
static float2 capturedMotion,capturedSpecMotion;static float capturedDepth,capturedLegacyProtection;
float2 resolveSpecularGuides(SpecSurface surface,float3 dir,float2 ndc,float2 size,float spread,out float3 albedo){albedo=SKY_SPEC_ALBEDO;return float2(0);}
"""
harness=harness.replace('float2 resolveSpecularGuides(',sky+'\nfloat2 resolveSpecularGuides(',1)
# Both signatures allow the same fixture to run against pre-fix baseline sources.
harness+='float2 resolveSpecularGuides(SpecSurface surface,float3 dir,float2 size,float spread,out float3 albedo){albedo=SKY_SPEC_ALBEDO;return float2(0);}\n'
harness+=constants+'\n'+body(guides,'public void capturePrimaryLodSource(')+'\n'+body(maths,'public bool distantVisible(')+'\n'
if 'public bool distantVisibleWithInterface(' in maths:harness+=body(maths,'public bool distantVisibleWithInterface(')+'\n'
else:harness+='bool distantVisibleWithInterface(float d,float r,float f,float3 p,float a,float4 g){return distantVisible(d,r,f,length(p),a,g.w); }\n'
harness+=function+r"""
[shader("compute")][numthreads(1,1,1)]
void interfacePlaneTests(uint3 tid:SV_DispatchThreadID){
 uint i=tid.x,b=i*6;float4 control=cases[b];
 gv_spec.normal=cases[b+3].xyz;gv_spec.biasNormal=cases[b+3].xyz;gv_spec.camRel=cases[b+2].xyz;
 gv_hitCamRel=cases[b+1].xyz;gv_previousHitCamRel=gv_hitCamRel;gv_motionUseRefracted=true;
 gv_normal=float3(0,1,0);gv_rough=.5;gv_albedo=float3(.5);gv_motionObjDisp=float3(0);
 worldPush.flags=uint(control.w);worldPush.camDelta=float3(0);
 worldPush.curViewProj=float4x4(1,0,0,0,0,1,0,0,0,0,0,.1,0,0,-1,0);worldPush.prevViewProj=worldPush.curViewProj;
 capturePrimaryLodSource(asuint(control.x));capturedInterface=float4(0);capturedLegacyProtection=0;
 writeGuides(int2(i,0),float3(0,0,-1),float2(0),float2(100),.001);
 LEGACY_EXPAND
 float4 guide=capturedInterface;
 float ordinaryDepth=cases[b+5].z>.5?cases[b+5].x:capturedDepth;
 float ordinaryDistance=cases[b+5].z>.5?cases[b+5].y:length(gv_hitCamRel);
 bool visible=distantVisibleWithInterface(ordinaryDepth,ordinaryDistance,control.y,cases[b+4].xyz,control.z,guide);
 results[i*3]=float4(float(visible),capturedDepth,float(gv_primaryOpaqueLod),float(gv_primaryWaterLod));
 results[i*3+1]=guide;results[i*3+2]=float4(capturedNormal.xyz,capturedAlbedo.x);
}
""".replace('LEGACY_EXPAND','' if vector else 'capturedInterface=float4(0,0,0,capturedLegacyProtection);')
if args.mutation=='ignore-plane':
 assert 'return distantVisible(' in harness
 start=harness.index('public bool distantVisibleWithInterface(');end=start+len(body(harness,'public bool distantVisibleWithInterface('))
 harness=harness[:start]+'bool distantVisibleWithInterface(float d,float r,float f,float3 p,float a,float4 g){return distantVisible(d,r,f,length(p),a,dot(g.xyz,g.xyz)>.25?1:g.w); }'+harness[end:]
elif args.mutation=='use-transmitted-plane':
 assert 'dot(gv_spec.biasNormal, gv_spec.camRel)' in harness
 harness=harness.replace('dot(gv_spec.biasNormal, gv_spec.camRel)','dot(gv_spec.biasNormal, gv_hitCamRel)')
elif args.mutation=='unprotect-near':
 harness=harness.replace('float4(0.0, 0.0, 0.0, 1.0)','float4(0.0, 0.0, 0.0, 0.0)')
slang=OUT/'plane.slang';cpp=OUT/'plane.cpp';dll=OUT/'plane.dll';slang.write_text(harness,encoding='utf-8')
subprocess.run([str(SDK/'Bin/slangc.exe'),str(slang),'-target','cpp','-o',str(cpp)],check=True)
subprocess.run([r'D:/program/mingw64/bin/g++.exe','-std=c++17','-O2','-shared','-static-libgcc','-static-libstdc++',str(cpp),'-o',str(dll)],check=True)
def case(name,flags,first,native,visible,normal=(0,1,0),ordinary=(0,-20,-200),depth=.001,alpha=1):return dict(name=name,flags=flags,first=first,native=native,visible=visible,normal=normal,ordinary=ordinary,depth=depth,alpha=alpha)
cases=[
 case('lod_water_native_building_front',water,(0,-10,-100),(0,-5,-50),True),
 case('lod_water_coplanar_different_rays',water,(0,-10,-100),(200,-10,-2000),False),
 case('lod_water_grazing_coplanar',water,(0,-10,-8000),(800,-10,-9000),False),
 case('lod_water_native_behind',water,(0,-10,-100),(0,-20,-50),False),
 case('lod_water_flip_normal',water,(0,-10,-100),(0,-5,-50),True,normal=(0,-1,0)),
 case('lod_water_transmitted_sky',water,(0,-10,-100),(0,-5,-50),True,ordinary=(0,0,-1e6)),
 case('near_water_stays_protected',nearwater,(0,-10,-100),(0,-5,-50),False),
 case('near_opaque_stays_protected',near,(0,-10,-100),(0,-5,-50),False),
 case('hand_stays_protected',hand,(0,0,-.4),(0,0,-.2),False,normal=(0,0,1)),
 case('lod_tag_hand_stays_protected',water|(1<<25),(0,-10,-100),(0,-5,-50),False),
 case('opaque_lod_native_front',opaque,(0,-10,-100),(0,-5,-50),True),
 case('opaque_lod_native_behind',opaque,(0,-10,-100),(0,-40,-400),False),
 case('sky_native_front',0,(0,0,-1e6),(0,-5,-50),True,normal=(0,0,0),ordinary=(0,0,-1e6)),
 case('lod_water_vertical_face_front',water,(-10,0,-100),(-5,0,-50),True,normal=(1,0,0)),
 case('lod_water_vertical_face_same',water,(-10,0,-100),(-10,300,-400),False,normal=(1,0,0)),
 case('lod_water_camera_on_plane',water,(0,0,-100),(0,-5,-50),False),
 case('lod_water_invalid_native_depth',water,(0,-10,-100),(0,-5,-50),False,depth=float('nan')),
 case('lod_water_invalid_native_point',water,(0,-10,-100),(0,float('nan'),-50),False),
 case('lod_water_invalid_alpha',water,(0,-10,-100),(0,-5,-50),False,alpha=0),
 case('lod_water_invalid_first_point',water,(0,float('nan'),-100),(0,-5,-50),False),
]
fixture_path=ROOT/'src/test/resources/dh-interface-plane/recorded-cases.json'
fixture=json.loads(fixture_path.read_text(encoding='utf-8'))
# The normal was not captured. Use the explicitly labeled horizontal-plane hypothesis;
# keep captured native coordinates and actual ordinary depth/distance unchanged.
camera=(2438.7695909187037,111.10307944720708,1244.0648409211253)
for recorded in fixture['cases']:
 source=recorded['recordedSource'];flags=(water if source&4 else near)|(source&3)
 if source&8:flags|=1<<25
 first=[a-b for a,b in zip(recorded['approximateFirstWorld'],camera)]
 normal=(0,1,0)
 if 'inferredPlaneHypothesis' in recorded:
  hypothesis=recorded['inferredPlaneHypothesis'];normal=tuple(hypothesis['normal']);first[1]=hypothesis['worldOffset']-camera[1]
 native=[a-b for a,b in zip(recorded['nativeWorld'],camera)]
 options=recorded['inputs']
 item=case(recorded['name'],flags,first,native,recorded['expectedNativeAfterFirstInterfaceCorrection'],normal=normal,depth=options['farDepth'],alpha=options['sourceAlpha'])
 item['recordedOrdinary']=(options['rtDepth'],options['rtDistance'],1,0)
 cases.append(item)
if args.recorded_only:cases=[c for c in cases if 'recordedOrdinary' in c]
records=[]
for c in cases:
 flag=struct.unpack('<f',struct.pack('<I',c['flags']))[0]
 records.extend([(flag,c['depth'],c['alpha'],1<<13),(*c['ordinary'],0),(*c['first'],0),(*c['normal'],0),(*c['native'],0),c.get('recordedOrdinary',(0,0,0,0))])
class F4(ctypes.Structure):_fields_=[(n,ctypes.c_float) for n in 'xyzw']
class Dispatch(ctypes.Structure):_fields_=[('start',ctypes.c_uint32*3),('end',ctypes.c_uint32*3)]
class Globals(ctypes.Structure):_fields_=[('results',ctypes.POINTER(F4)),('nr',ctypes.c_size_t),('cases',ctypes.POINTER(F4)),('nc',ctypes.c_size_t)]
inputs=(F4*len(records))(*(F4(*x) for x in records));outputs=(F4*(len(cases)*3))();state=Globals(outputs,len(outputs),inputs,len(inputs));dispatch=Dispatch((0,0,0),(len(cases),1,1))
fn=ctypes.CDLL(str(dll)).interfacePlaneTests;fn.argtypes=[ctypes.POINTER(Dispatch),ctypes.c_void_p,ctypes.POINTER(Globals)];fn(ctypes.byref(dispatch),None,ctypes.byref(state))
results=[dict(case=c['name'],actual=bool(outputs[i*3].x),expected=c['visible'],guide=[getattr(outputs[i*3+1],n) for n in 'xyzw']) for i,c in enumerate(cases)]
(OUT/'results.json').write_text(json.dumps(dict(source=str(ROOT),format='float4' if vector else 'legacy scalar',cases=results,recordedFixture=str(fixture_path),recordedInputHashes=fixture['hashes'],recordedPlaneLimitation='Plane normal/Y64 are a labeled hypothesis from the connected observed strip; native points and ordinary inputs are actual capture. No recorded normal is invented.',scope='actual CH flags -> complete production writeGuides -> actual visibility; geometric boundary fixtures, not full GPU acceptance'),indent=2),encoding='utf-8')
for r in results:assert r['actual']==r['expected'],r
print('INTERFACE_PLANE_PASS cases='+str(len(results)))
