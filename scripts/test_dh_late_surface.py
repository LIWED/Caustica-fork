"""Replay actual native packets through the production late compositor, with ownership colors."""
from pathlib import Path
import ctypes, hashlib, json, subprocess, sys
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'build/late-surface-check'
OUT.mkdir(parents=True, exist_ok=True)
p = Path(sys.argv[1])
meta = json.loads(p.read_text(encoding='utf-8-sig'))
raw = p.with_suffix('.bin').read_bytes()
original = np.frombuffer(p.with_suffix('.params.bin').read_bytes(), '<f4').copy()
w, h = meta['source']; rw, rh = meta['render']
a, b, c, d = meta['offsets']
assert meta['nativeSurfaceEnabled'] and meta['packetVersion'] in (1, 2, 3)
assert len(raw) == meta['bytes'] and len(original) * 4 == 544
packet = np.frombuffer(raw, np.uint8, count=w*h*4, offset=a).reshape(h, w, 4).astype(np.float32) / 255
native_depth = np.frombuffer(raw, '<f4', count=w*h, offset=b).reshape(h, w).copy()
guide = np.frombuffer(raw, '<f4', count=rw*rh, offset=c).reshape(rh, rw).copy()
protect = np.frombuffer(raw, '<f4', count=rw*rh*4, offset=d).reshape(rh, rw, 4).copy()
dw, dh = np.rint(original[84:86]).astype(int)
sdk = Path('F:/mygit/test/Caustica_n/Caustica-fork/.toolchain/VulkanSDK/1.4.350.0')
subprocess.run([str(sdk/'Bin/slangc.exe'), str(ROOT/'shaders/world/distant_terrain.comp.slang'),
                '-I', str(ROOT/'shaders/world'), '-target', 'cpp', '-matrix-layout-column-major',
                '-o', str(OUT/'runtime.cpp')], check=True)
subprocess.run(['D:/program/mingw64/bin/g++.exe', '-std=c++17', '-O2', '-fno-strict-aliasing',
                '-shared', '-static-libgcc', '-static-libstdc++',
                str(ROOT/'src/test/cpp/distant_terrain_cpu.cpp'), '-I', str(OUT),
                '-o', str(OUT/'runtime.dll')], check=True)
ptr = ctypes.POINTER(ctypes.c_float)
fn = ctypes.CDLL(str(OUT/'runtime.dll')).runDistantTerrainSurfaceCpu
fn.argtypes = [ptr]*9 + [ctypes.c_int]*6
fn.restype = ctypes.c_int

def replay(available, metadata):
    uniform = original.copy()
    uniform[90] = 1; uniform[118] = 0; uniform[119] = float(available)
    uniform.view('<u8')[66] = 0
    out = np.zeros((dh, dw, 4), np.float32)
    hdr = np.full_like(out, .125); hdr[:, :, 3] = 1
    depth = guide.copy(); protection = protect.copy()
    motion = np.full((rh, rw, 2), 123.0, np.float32)
    native_color = np.ones((h, w, 4), np.float32)
    arrays = [uniform, out, hdr, depth, motion, protection, native_color, native_depth.copy(), metadata.copy()]
    errors = fn(*(v.ctypes.data_as(ptr) for v in arrays), dw, dh, rw, rh, w, h)
    assert errors == 0
    return out[:, :, 0] > .5, out

legacy, _ = replay(False, packet)
trusted, color = replay(True, packet)
unknown = packet.copy(); unknown[:, :, 2] = 0
unknown_mask, _ = replay(True, unknown)
invalid_face = packet.copy(); invalid_face[:, :, 0] = 6/255
invalid_mask, _ = replay(True, invalid_face)
invalid_material = packet.copy(); invalid_material[:, :, 1] = 14/255
material_mask, _ = replay(True, invalid_material)
nonfinite = packet.copy(); nonfinite[:, :, 0] = np.nan
nonfinite_mask, _ = replay(True, nonfinite)
mixed = packet.copy(); mixed[:, :w//2, 2] = 0
mixed_mask, _ = replay(True, mixed)
report = dict(capture=p.name, inputSha256=hashlib.sha256(raw).hexdigest(),
              legacyLitOverrides=int(legacy.sum()), trustedSurfaceLitOverrides=int(trusted.sum()),
              unknownMetadataLitOverrides=int(unknown_mask.sum()), invalidFaceLitOverrides=int(invalid_mask.sum()),
              invalidMaterialLitOverrides=int(material_mask.sum()), nonfiniteMetadataLitOverrides=int(nonfinite_mask.sum()),
              mixedMetadataLitOverrides=int(mixed_mask.sum()),
              scope='Production compositor with recorded metadata/depth/guides, derived constant RGB and fog disabled; not observed screenshot white-pixel counts or DLSS output')
(OUT/'results.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
print(json.dumps(report), flush=True)
assert legacy.any(), 'Missing red control: recording no longer exercises the old late-color branch'
assert not trusted.any(), 'Trusted same-frame native surface is still overwritten by unfiltered legacy lit RGB'
assert np.array_equal(legacy, unknown_mask), 'Unknown generation metadata lost its native fallback'
assert np.array_equal(legacy, invalid_mask), 'Invalid face lost its native fallback'
assert np.array_equal(legacy, material_mask), 'Unsupported material lost its native fallback'
assert np.array_equal(legacy, nonfinite_mask), 'Nonfinite metadata lost its native fallback'
assert 0 < mixed_mask.sum() < legacy.sum(), 'Per-texel unknown metadata does not retain fallback independently'
assert np.all(color[:, :, 0] == .125), 'RR-resolved color changed despite trusted native surface'
print('LATE_SURFACE_PASS')
