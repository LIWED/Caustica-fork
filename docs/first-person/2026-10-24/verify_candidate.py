from pathlib import Path
import zipfile, hashlib, json, subprocess, xml.etree.ElementTree as ET

repo = Path.cwd()
jar = repo / 'build/libs/caustica-0.5.jar'
sha = lambda data: hashlib.sha256(data).hexdigest()
with zipfile.ZipFile(jar) as z:
    names = z.namelist()
    assert len(names) == len(set(names)), 'Duplicate JAR entries'
    root = repo / 'build/classes/java/main'
    classes = {p.relative_to(root).as_posix(): p for p in root.rglob('*.class')}
    assert {n for n in names if n.endswith('.class')} == set(classes), 'Stale or missing classes'
    for name, path in classes.items():
        assert z.read(name) == path.read_bytes(), name
    root = repo / 'build/generated/shaders'
    shaders = {p.relative_to(root).as_posix(): p for p in root.rglob('*.spv')}
    assert set(shaders) == {n for n in names if n.endswith('.spv')}
    assert len(shaders) == 22
    for name, path in shaders.items():
        assert z.read(name) == path.read_bytes(), name
    assert 'dev/comfyfluffy/caustica/rt/RtAirFog.class' in names
    assert 'dev/comfyfluffy/caustica/rt/RtAirFog$Profile.class' in names
    assert 'dev/comfyfluffy/caustica/rt/terrain/RtFogExposure.class' in names
    assert 'dev/comfyfluffy/caustica/rt/RtFogNoise.class' in names
    mixins=json.loads(z.read('caustica.mixins.json'))
    assert 'GameRendererInvoker' in mixins['client'] and 'ItemInHandRendererMixin' in mixins['client']
    assert 'dev/comfyfluffy/caustica/rt/entity/RtFirstPerson.class' in names
    assert mixins==json.loads((repo/'src/main/resources/caustica.mixins.json').read_text(encoding='utf-8'))
    version = json.loads(z.read('fabric.mod.json'))['version']
    assert version == '0.5'
    vendor = repo.parent / 'Caustica-fork/third_party/DLSS/lib/Windows_x86_64/rel'
    native_sources = {
        'ngxshim.dll': repo / 'build/native/ngx_shim/release/ngxshim.dll',
        'nvngx_dlssd.dll': vendor / 'nvngx_dlssd.dll',
        'nvngx_dlssg.dll': vendor / 'nvngx_dlssg.dll'}
    native_hashes = {}
    for name, path in native_sources.items():
        data = z.read('caustica/natives/windows-x64/' + name)
        assert data == path.read_bytes(), name
        native_hashes[name] = sha(data)
    assert b'ngxshim_set_dlssg_jitter\0' in z.read('caustica/natives/windows-x64/ngxshim.dll')
    flag = z.read('caustica/fg-present-diagnostics.properties').decode()
    assert 'duplicatePresent=false' in flag and '${' not in flag
    for name in ['assets/caustica/lang/en_us.json', 'assets/caustica/lang/zh_cn.json']:
        assert json.loads(z.read(name)) == json.loads((repo / 'src/main/resources' / name).read_text(encoding='utf-8'))
    assert not any('restir' in name.lower() for name in names)
    licenses = {
        'LICENSE.md': repo / 'LICENSE.md', 'COPYING': repo / 'COPYING',
        'COPYING.LESSER': repo / 'COPYING.LESSER',
        'THIRD_PARTY_NOTICES.md': repo / 'THIRD_PARTY_NOTICES.md',
        'NVIDIA-DLSS-LICENSE.txt': repo / 'docs/licenses/NVIDIA-DLSS-LICENSE.txt'}
    for name, path in licenses.items():
        assert z.read('META-INF/' + name) == path.read_bytes(), name

suites = [ET.parse(path).getroot() for path in (repo / 'build/test-results/test').glob('TEST-*.xml')]
counts = {key: sum(int(s.get(key, '0')) for s in suites) for key in ['tests', 'failures', 'errors', 'skipped']}
assert counts['tests'] == 125 and counts['failures'] == counts['errors'] == counts['skipped'] == 0
result = {
    'branch': subprocess.check_output(['git', 'branch', '--show-current']).decode().strip(),
    'base': subprocess.check_output(['git', 'rev-parse', 'HEAD']).decode().strip(),
    'jar': str(jar), 'sha256': sha(jar.read_bytes()), 'version': version,
    'classes': len(classes), 'shaders': len(shaders), 'native_hashes': native_hashes,
    'diagnostic_duplicate_present': False, 'test_totals': counts,
    'checks': 'All packaged classes and shaders match current build; native DLLs match rebuilt shim and SDK; version, locales, licenses and real FG marker checked.'}
(repo / 'build/hand-resize/candidate.json').write_bytes(json.dumps(result, indent=2).encode())
print(json.dumps({key: result[key] for key in ['branch', 'base', 'sha256', 'classes', 'shaders', 'test_totals']}, indent=2))
