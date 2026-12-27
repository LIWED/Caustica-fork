from pathlib import Path
import re, json

root = Path('build/storm-lightning')
result = {}
for stage in ['world-chit', 'world-anyhit']:
    lines = (root / (stage + '.spvasm')).read_text(encoding='utf-8').splitlines()
    start = next(i for i, line in enumerate(lines) if 'OpBitwiseAnd' in line and '%uint_67108864' in line)
    masked = lines[start].split('=')[0].strip()
    comparison = next(line for line in lines[start:start + 30] if 'OpINotEqual' in line and masked in line)
    condition = comparison.split('=')[0].strip()
    branch = next(line.strip().split() for line in lines[start:start + 35]
                  if line.strip().startswith('OpBranchConditional ' + condition + ' '))
    entry = branch[2]
    blocks = {}
    current = None
    for line in lines:
        label = re.match(r'\s*(%\S+) = OpLabel\b', line)
        if label:
            current = label.group(1)
            blocks[current] = []
        elif current is not None:
            blocks[current].append(line.strip())
    pending, visited = [entry], set()
    endings = set()
    while pending:
        label = pending.pop()
        if label in visited:
            continue
        visited.add(label)
        for line in blocks[label]:
            m = re.match(r'(?:%\S+ = )?(Op\w+)\b', line)
            if not m:
                continue
            op = m.group(1)
            assert not op.startswith('OpImage'), (stage, 'Lightning reads a texture', line)
            assert op != 'OpFunctionCall', (stage, 'Uninspected helper in lightning branch', line)
            if op == 'OpBranchConditional':
                pending.extend(line.split()[2:4])
            elif op == 'OpBranch':
                pending.append(line.split()[1])
            elif op == 'OpSwitch':
                pending.extend(x for x in line.split()[2:] if x.startswith('%'))
            elif op in ['OpReturn', 'OpReturnValue', 'OpIgnoreIntersectionKHR', 'OpTerminateRayKHR']:
                endings.add(op)
                break
    assert endings
    result[stage] = {'entry': entry, 'blocks_checked': len(visited), 'endings': sorted(endings),
                     'texture_operations': 0, 'flag': '1<<26',
                     'claim': 'Compiled lightning control flow returns without image query/sample operations.'}
(root / 'shader-audit.json').write_bytes(json.dumps(result, indent=2).encode())
print(json.dumps(result, indent=2))
