HARNESS: claude-code
MODEL: claude-opus-5-5 (Claude Code `opus`, effort per work order)

STATUS: COMPLETE
OWNER: deploy-engineer
WORK ORDER: P15-D-IMGZ3, the image push at Z3 plus an offline smoke, in imageZ3.
FILES CREATED: in `target/deploy-engineer/p14/`: `image-8aa7b9e.json` (receipt) and its
`.log`, plus `offline-smoke-8aa7b9e.json` (a copy of the receipt from stdout) and its
`.log`. The imageZ3 smoke receipt (git-ignored) is
`scripts/target/smoke/8aa7b9e9c6c8fc7b1c893b5961eb7958c3ed3f1a/offline-smoke-20261130.json`.
FILES MODIFIED: none
COMMANDS RUN: preflight (git, gate lines, package digest, sts); `push-image.sh`;
`smoke-test.sh --offline`; a read-only read of the harness question and asserts.
TEST RESULTS:
- `bash scripts/smoke-test.sh --offline`: pass,
  `==> release: verified smoke receipt scripts/target/smoke/8aa7b9e.../offline-smoke-20261130.json`.
VALIDATION RESULTS:
- Preflight: imageZ3 at 8aa7b9e, status empty; 8aa7b9e is an ancestor of main d812452. The
  gate "Release at Z3" has config digest sha256:55cc6629...5e30, cost 0.01 and budget 18.53;
  package.json is equal. Credentials valid (762197749394).
- Push: exit 0, `VERIFIED CREATED 8aa7b9e...`.
- imageDigest sha256:b49eba9e502a21a4ca1592139ad12fb63413441eda88a7db710b964e67ba8413.
- configDigest sha256:55cc6629d40fe6674c17467be4b1b45c4c5dfdbaff1b27e0674b5c41bc0e5e30,
  equal to the signed value. Receipt SHA-256 a648c940...1b76.
- Smoke receipt: `succeeded`, `offline-local-stand-ins`, JDK 17.0.21.1.2, package manifest
  84d87d15...cee4, service JAR 1f9c2d30...b9e8. Receipt SHA-256 d3d4e757...5a99.
- Question: "Who has the most distinct coauthors?" (graph-only).
- Answer: one claim, not abstained. It names fixture researcher `researcher:sc1:bbbb...`
  with `DISTINCT_COAUTHOR_COUNT` 2. The wrapper does not store the answer text.
- Evidence: `evidence:062a161a574f8576fedd8979974e6129`, type METRIC, with run provenance;
  the same ID as the Nov 24 receipts.
- Claim verification: `VERIFIED`; it resolves via `/v1/evidence` and `/v1/explain`, and an
  idempotent replay was checked.
- imageZ3 status empty at the end.
ASSUMPTIONS: none
RISKS: none
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: the release plan at Z3 takes `--runtime-revision 8aa7b9e... --image-digest
sha256:b49eba9e...8413`.
