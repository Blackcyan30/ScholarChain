# Module `services`

## Purpose

REST models, routes, health checks and runtime composition.

## Owner and paths

- Owner: service-engineer (documentation-engineer owns only this file).
- sbt project: `services`; folder: `modules/services`.
- Source roots, empty `.gitkeep` placeholders only:
  - `modules/services/src/main/scala`
- Unit-test root: `tests/module-unit/services/` (never `src/test`).

## Public API

None yet.
No source exists, so there is nothing to document or to test black-box.

## Done

- The sbt project compiles with no application logic (phase 2).
- Source and unit-test roots exist as `.gitkeep` placeholders.

## Not done

- All application code and all unit tests.
- No test case exists; `sbt check` reports 0 test cases for this module.

## Known issues

It has no main class yet, and the image ENTRYPOINT uses `-jar`.
The image cannot start until a main class exists.
Docker is not installed on this machine, so `dockerLocal` has never built the image.

## Dependencies

- Projects: `core`, `rag`, `storage`.
- Library: logback-classic 1.5.38, Runtime scope, only in this module.
- Packaged by `services/assembly` into `target/services/`.
- `dockerLocal` builds the image from `docker/services/Dockerfile`.

Allowed by the boundary table in `AGENTS.md`; no module depends on `services`.
