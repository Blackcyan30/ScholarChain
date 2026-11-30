# P15-T85 gate scripts for Z3 (run from the main checkout root; each takes the gate path as argv[1], default the phase 15 gate)
All three were dry-run in sequence on a renamed copy of main c338e1b: 33 fields, no duplicates.

## sign1_z3.py

Sign 1 (image). Replace <CONFIG-DIGEST-Z3> with image.configDigest from the Z3 package before running, or edit the line after.

```python
import sys
p = sys.argv[1] if len(sys.argv) > 1 else 'docs/agent-runs/phase-15/human-gate.md'
s = open(p).read()
pairs = [
    ('## Release at Z2: runtime 950e631 over the X pipeline, loader and three-Region ingestion window\n',
     '## Release at Z3: runtime 8aa7b9e over the X pipeline, loader window re-opened to 22:00Z, starts off\n\n'
     'Z2 applied but stayed APPLIED (pipeline binding at X), its query label did not match the metrics\n'
     'rows and the loader submit timed out, so Neptune did not load; Z3 fixes all three.\n\n'
     '### Earlier: release at Z2\n'),
    ('APPROVED-COMMIT: 950e631187adae2b9b2a369b26df3611572fdc7b\n',
     'APPROVED-COMMIT: 8aa7b9e9c6c8fc7b1c893b5961eb7958c3ed3f1a\n'),
    ('APPROVED-IMAGE-CONFIG-DIGEST: sha256:179c241848a890ebfc7cfa78e8b6cf8592f9c84592a4e03b02a79c1cc82f0909\n',
     'APPROVED-IMAGE-CONFIG-DIGEST: <CONFIG-DIGEST-Z3>\n'),
    ('APPROVED-PLAN-SHA256: 4ed41e9e1487869f9844d48b0756c4e1565e83ac8af21cbabe4ca6dc4ca9f4cf\n', ''),
    ('COST-ESTIMATE-USD: 2.20\n', ''),
    ('BUDGET-REMAINING-USD: 18.56\n', 'BUDGET-REMAINING-USD: 18.53\n'),
    ('APPROVED-WINDOW-LAUNCH-BY: 2026-11-30T20:00:00Z\n', 'APPROVED-WINDOW-LAUNCH-BY: 2026-11-30T22:00:00Z\n'),
]
for old, new in pairs:
    assert s.count(old) == 1, old
    s = s.replace(old, new)
open(p, 'w').write(s)
print('sign 1 at Z3 written')
```

## sign2_z3.py

Sign 2 (release plan). argv[2] = the Z3 plan SHA-256.

```python
import sys
p = sys.argv[1] if len(sys.argv) > 1 else 'docs/agent-runs/phase-15/human-gate.md'
plan = sys.argv[2] if len(sys.argv) > 2 else '<Z3-PLAN>'
s = open(p).read()
old = 'IMAGE-PUSH-COST-ESTIMATE-USD: 0.01\nBUDGET-REMAINING-USD: 18.53\n'
assert s.count(old) == 1, old
s = s.replace(old, 'IMAGE-PUSH-COST-ESTIMATE-USD: 0.01\nAPPROVED-PLAN-SHA256: ' + plan + '\n'
                   'COST-ESTIMATE-USD: 1.35\nBUDGET-REMAINING-USD: 18.52\n')
open(p, 'w').write(s)
print('sign 2 at Z3 written')
```

## sign3_z3.py

Sign 3, loader part. argv[2] = the Z3 loader task definition ARN from the release outputs.

```python
import sys, re
p = sys.argv[1] if len(sys.argv) > 1 else 'docs/agent-runs/phase-15/human-gate.md'
taskdef = sys.argv[2] if len(sys.argv) > 2 else '<TASKDEF-Z3>'
assert taskdef == '<TASKDEF-Z3>' or re.fullmatch(
    r'arn:aws:ecs:us-east-2:762197749394:task-definition/scholarchain-course-neptune-loader:[1-9][0-9]*', taskdef)
s = open(p).read()
pairs = [
    ('APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN: arn:aws:ecs:us-east-2:762197749394:task-definition/'
     'scholarchain-course-neptune-loader:2\n',
     'APPROVED-WINDOW-LOADER-TASK-DEFINITION-ARN: ' + taskdef + '\n'),
    ('BUDGET-REMAINING-USD: 18.52\n', 'BUDGET-REMAINING-USD: 17.17\n'),
]
for old, new in pairs:
    assert s.count(old) == 1, old
    s = s.replace(old, new)
open(p, 'w').write(s)
print('sign 3 (loader) at Z3 written')
```
