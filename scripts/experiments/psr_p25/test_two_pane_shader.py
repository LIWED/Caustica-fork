"""Execute the candidate Slang inverse on the CPU against the scalar oracle."""
import ctypes as c
import json
import math
import os
from pathlib import Path
import shutil
import subprocess

from two_parallel import Pane, transmit


def compile_inverse():
    here = Path(__file__).resolve().parent
    scratch = here.parents[2]/"build/psr-p25b/inverse-test"
    scratch.mkdir(parents=True,exist_ok=True)
    source = (here/"two_pane_guide.slang").read_text("utf-8")
    layout = source[source.index("struct PaneWalk"):source.index("public static uint")]
    solve = source[source.index("bool paneInverse"):source.index("void preparePaneGuide")]
    admission = source[source.index("bool paneInterfaceAdmissible"):source.index("bool paneWalk")]
    shader = scratch/"inverse_test.slang"
    shader.write_text(layout+admission+solve+"""
RWStructuredBuffer<float> data;

[shader("compute")]
[numthreads(1,1,1)]
void inverseCases(uint3 id : SV_DispatchThreadID) {
    uint b = id.x*17u;
    PaneWalk path = {};
    path.axis = float3(0,0,1);
    for (uint j=0u; j<4u; ++j) path.positions[j] = float3(0,0,data[b+j]);
    path.ior = float2(data[b+4u],data[b+5u]);
    path.terminal = float3(data[b+6u],data[b+7u],data[b+8u]);
    path.sky = data[b+9u]>0.0;
    float3 eye = float3(data[b+10u],data[b+11u],data[b+12u]);
    float3 result;
    bool ok = paneInverse(path,eye,result);
    data[b+13u] = ok ? 1.0 : 0.0;
    data[b+14u] = result.x;
    data[b+15u] = result.y;
    data[b+16u] = result.z;
}

[shader("compute")]
[numthreads(1,1,1)]
void admissionCases(uint3 id : SV_DispatchThreadID) {
    uint b = id.x*8u;
    bool ok = paneInterfaceAdmissible(data[b],0.001,data[b+1u]>0, data[b+2u]>0,
            data[b+3u]>0,data[b+4u]>0,data[b+5u],data[b+6u]);
    data[b+7u] = ok ? 1.0 : 0.0;
}
""",encoding="utf-8")
    sdk = os.getenv("VULKAN_SDK")
    slang = str(Path(sdk)/"Bin/slangc.exe") if sdk else shutil.which("slangc")
    cxx = shutil.which("g++")
    if not slang or not cxx:
        raise SystemExit("VULKAN_SDK/slangc and g++ are required")
    cpp = scratch/"inverse_test.cpp"
    dll = scratch/("inverse_test.dll" if os.name=="nt" else "inverse_test.so")
    subprocess.run([slang,str(shader),"-target","cpp","-o",str(cpp)],check=True)
    flags = ["-static-libgcc","-static-libstdc++"] if os.name=="nt" else ["-fPIC"]
    subprocess.run([cxx,"-std=c++17","-O2","-shared",*flags,str(cpp),"-o",str(dll)],check=True)
    return dll


class Dispatch(c.Structure):
    _fields_ = [("start",c.c_uint32*3),("end",c.c_uint32*3)]


class Globals(c.Structure):
    _fields_ = [("data",c.POINTER(c.c_float)),("count",c.c_size_t)]


def verify():
    library = c.CDLL(str(compile_inverse()))
    run = library.inverseCases
    run.argtypes = [c.POINTER(Dispatch),c.c_void_p,c.POINTER(Globals)]
    run.restype = None
    rows, expected = [],[]
    for thickness,ior in (((0.2,0.8),(1.52,1.52)),((0.02,1.7),(1.45,1.7))):
        z = (2.0,2.0+thickness[0],3.1,3.1+thickness[1])
        slabs = tuple(Pane(z[2*i],z[2*i+1],ior[i],(-50,-50),(50,50)) for i in range(2))
        for eye in ((0,0,0),(0.6,-0.08,0.27),(-0.22,0.85,-0.12)):
            for endpoint in ((0,0,6),(1.35,-0.88,6),(6.2,0.45,15),(-12,-3,72)):
                answer,_ = transmit(eye,slabs,endpoint=endpoint)
                rows.extend((*z,*ior,*endpoint,0,*eye,0,0,0,0))
                expected.append(answer)
        for target,sky in (((0,0,1),True),((0.4,-0.3,math.sqrt(0.75)),True),
                           ((0,0,-1),True),((1.0e10,0,6),False),((0,0,2.2),False)):
            rows.extend((*z,*ior,*target,float(sky),0,0,0,0,0,0,0))
            expected.append(target if sky and target[2]>0 else None)
    data = (c.c_float*len(rows))(*rows)
    globals_ = Globals(data,len(rows))
    run(c.byref(Dispatch((0,0,0),(len(expected),1,1))),None,c.byref(globals_))
    errors = []
    for i,truth in enumerate(expected):
        valid,*direction = data[17*i+13:17*i+17]
        assert bool(valid)==(truth is not None),(i,valid,truth,direction)
        if truth is not None:
            error = math.sqrt(sum((a-b)**2 for a,b in zip(direction,truth)))
            assert error<1e-6,(i,error,truth,direction)
            errors.append(error)
    print(f"{len(expected)} candidate Slang inverse cases passed, max direction error {max(errors):.3g}")
    verify_admission(library)


def verify_admission(library):
    cases = [
        ((1,1,1,1,1,0.0025,1.52),True),
        ((1,1,1,0,0,0.0025,1.52),True),
        ((1,1,1,1,0,0.0025,1.52),False),
        ((1,1,0,1,1,0.0025,1.52),False),
        ((1,1,1,1,1,0.04,1.52),False),
        ((1,1,1,1,1,0.0025,1.31),False),
        ((1,0,1,1,1,0.0025,1.52),False),
        ((float("nan"),1,1,1,1,0.0025,1.52),False),
    ]
    cases.append(((0.0006045,0,1,0,1,0.0025,1.52),False))
    here = Path(__file__).resolve().parent
    archived = (here.parents[2]/"build/psr-p25-facets/run-wedge-two-pane-facets/results.json")
    if archived.is_file():
        for sample in json.loads(archived.read_text("utf-8"))["samples"]:
            enters = int(sample["entering"])
            cases.append(((sample["hit_t"],1,1,enters,enters,0.0025,1.52),False))
    control_count = 0
    if (here.parents[2]/"build/psr-p25/run-wedge-two-pane-final/capture").is_dir():
        from analyze_two_pane import GAME, NEAR_BLOCKER_Z, STAGES, packets, read
        for stage in STAGES:
            for file in packets(GAME,"two-pane-gap-"+stage):
                meta,values,_,_ = read(file)
                first_exit = values[...,176:192]
                gap = values[...,192:208]
                z = gap[...,3].astype(float)+meta["camera"][2]
                hit = (first_exit[...,13]==3)&(gap[...,0]==1)&(abs(z-NEAR_BLOCKER_Z)<0.0002)
                hit &= (gap[...,12]>0)&(gap[...,12]<0.001)
                for distance in gap[hit,12]:
                    cases.append(((float(distance),0,1,0,1,0.5,1.0),False))
                    control_count += 1
        assert control_count==11752,control_count
    flat = [value for fields,_ in cases for value in (*fields,0)]
    data = (c.c_float*len(flat))(*flat)
    globals_ = Globals(data,len(flat))
    run = library.admissionCases
    run.argtypes = [c.POINTER(Dispatch),c.c_void_p,c.POINTER(Globals)]
    run.restype = None
    run(c.byref(Dispatch((0,0,0),(len(cases),1,1))),None,c.byref(globals_))
    assert all(bool(data[8*i+7])==expected for i,(_,expected) in enumerate(cases))
    print(f"{len(cases)} interface admission cases passed, including {control_count} captured opaque blockers")


if __name__=="__main__":
    verify()
