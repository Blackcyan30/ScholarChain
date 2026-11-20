HARNESS: claude-code
MODEL: sonnet (standard tier)

STATUS: COMPLETE
OWNER: build-engineer
WORK ORDER: phase 02, task T4 (packaging: packageJobs, dockerLocal, compose decision)

FILES CREATED:
- /home/talha/dev/ScholarChain/docker/services/Dockerfile

FILES MODIFIED:
- /home/talha/dev/ScholarChain/build.sbt (packagingSettings, dockerSettings, aliases packageJobs and dockerLocal)
- /home/talha/dev/ScholarChain/project/Versions.scala (added pluginSbtAssembly)
- /home/talha/dev/ScholarChain/project/plugins.sbt (sbt-assembly with a justification comment)

COMMANDS RUN (all observed, with `source toolchain/env.sh`):
- curl against the Docker Hub registry HTTP API (token, tags list, manifest HEAD)
- curl to Maven Central for the sbt-assembly metadata
- `sbt -batch fmt packageJobs`
- `sbt -batch hadoop/clean hadoop/assembly` (reproducibility check)
- `sbt -batch dockerLocal`
- `sbt -batch services/assembly`
- `sbt -batch fmt check`
- unzip -l, sha256sum, ls

TEST RESULTS:
- `sbt fmt check` is green: format check, compile, Test/compile and test all succeeded.
- `markTestRun: 9 project test runs passed`; `.claude/.last-test-run` was touched (04:50).
- No tests exist yet, so that is 0 test cases.
- `check` does not call assembly or dockerLocal.

VALIDATION RESULTS:
1. Version ledger (project/Versions.scala, after this task):
   - scala3 3.3.9
   - hadoop 3.4.1
   - spark 3.5.9
   - upickle 4.4.3
   - munit 1.3.6
   - slf4j 2.0.20
   - logback 1.5.38
   - pluginSbtScalafmt 2.6.2
   - pluginSbtAssembly 2.5.0 (new; latest on Maven Central, release 2.5.0)
   - sbt 1.13.1 (project/build.properties); scalafmt-core stays in .scalafmt.conf.
2. Plugins:
   - sbt-scalafmt 2.6.2 for fmt and the format check.
   - sbt-assembly 2.5.0 (new). One plugin builds both the EMR job jars and the services jar.
     Provided Hadoop and Spark exclusion and the merge rules live in one place.
     It is chosen over sbt-native-packager because EMR needs one self-contained jar and
     the image is a plain Dockerfile.
   - The version is read from the ledger by plugins.sbt, the same mechanism as scalafmt.
3. packageJobs = `hadoop/assembly; entityResolution/assembly; sparkAnalytics/assembly`.
   - Jobs are hadoop, entityResolution and sparkAnalytics.
   - storage is NOT a job: it is a library bundled into the services jar via rag and services.
     If storage loaders later run as their own EMR step or task, add the assembly settings
     to storage and add it to the alias (a one-line change, noted in a build.sbt comment).
   - Output is target/jobs/ (git-ignored through target/), named `<project>-0.1.0-SNAPSHOT.jar`.
   - Observed jars, all in /home/talha/dev/ScholarChain/target/jobs/:
     - hadoop-0.1.0-SNAPSHOT.jar, 8728134 bytes
     - entityResolution-0.1.0-SNAPSHOT.jar, 8728141 bytes
     - sparkAnalytics-0.1.0-SNAPSHOT.jar, 8728142 bytes
     - services-0.1.0-SNAPSHOT.jar, 9668640 bytes (built by `services/assembly`, which is not in packageJobs)
   - Each job jar has 4284 entries and holds no org/apache/hadoop or org/apache/spark class (count 0 for hadoop and sparkAnalytics).
   - The Scala 3 library and uPickle are inside. Near-empty modules still weigh 8.7 MB because of those two.
   - The services jar contains logback (Runtime scope), as intended.
   - A clean rebuild of the hadoop jar gave an identical sha256, so jar output is reproducible.
   - Merge rules: concat META-INF/services, discard signatures, MANIFEST and module-info, first-wins otherwise.
   - assembly's own `test` is disabled, because `check` owns testing.
   - No deployment, upload or S3 path anywhere.
4. dockerLocal = alias for `services/dockerLocalBuild`.
   - The task first checks that `docker info` works, then runs assembly.
   - It stages target/docker/services/ with app.jar and the Dockerfile, then runs `docker build -t scholarchain-services:local`.
   - No push, no registry, no ECR or account ID.
   - Plain Dockerfile rather than sbt-native-packager: the file is a reviewable pinned-base, non-root, percent-memory policy with no generated layers and no extra plugin version to maintain.
   - Observed on this machine (no docker): `[error] dockerLocal needs the docker CLI on PATH and a running daemon; `docker` was not found or failed. Install Docker locally and rerun. Nothing was built.`
   - It is a clean message with no stack trace (MessageOnlyException), and nothing is built or staged.
   - The success path of the docker build is UNTESTED, since docker is absent.
5. Image base: `docker.io/library/amazoncorretto:17.0.21-al2023-headless@sha256:dae4ff04ffa0bca0f1daf5761dc30dfaf52156025fdf8cb5ef6f340ae61cee0c`.
   - Corretto 17.0.21 matches the toolchain pin 17.0.21.1.2.
   - Verification: an anonymous token from auth.docker.io for repository library/amazoncorretto, then the tag existed in `/v2/.../tags/list`.
   - Then a HEAD on `/v2/library/amazoncorretto/manifests/17.0.21-al2023-headless`, with an Accept header for OCI index and Docker manifest list, returned 200 and the Docker-Content-Digest header above.
   - That is the multi-arch index digest.
   - The base is referenced from docker.io, the registry actually queried.
6. Memory and user:
   - Memory: ENTRYPOINT is `java -XX:InitialRAMPercentage=25 -XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -jar /opt/scholarchain/app.jar`, with no fixed -Xmx.
   - Non-root: `COPY --chown=10001:10001` plus `USER 10001:10001`, a numeric UID so no useradd or distro tool is needed.
   - No ENV, secrets or endpoints in the image.
   - Dockerfile lint by reading (hadolint, docker and podman are all absent): exact tag plus digest, exec-form ENTRYPOINT, no ADD or RUN, no latest, USER set, and COPY paths match the staging layout.
7. Compose file: NOT created.
   - No emulators or test dependencies are needed yet. Contract tests are AWS-free and in-process, and no module code exists.
   - Create it when a module owner shows a concrete need (for example a DynamoDB-local or S3 emulator for storage tests).
8. Module dependency graph is unchanged:
   - core has no module dependencies.
   - hadoop, entityResolution, sparkAnalytics and storage depend on core.
   - rag depends on core and storage.
   - services depends on core, rag and storage.
   - contractTests depends on all seven; nothing depends on it; the graph is acyclic.
9. Environment input surface: still ZERO variables read.
   - The build header is unchanged.
   - dockerLocal only executes the `docker` binary, found through the shell PATH, and reads no variable itself.
10. Compatibility risks: no new Scala 3, Hadoop or Spark risk.
   - The earlier Spark 2.13 versus EMR 2.12 binary risk is unchanged, and jobs must still be proven on a real EMR step.
   - Spark and Hadoop being absent from the jar is observed.

ASSUMPTIONS:
- One fat jar per job is acceptable for EMR (`spark-submit` / `hadoop jar` with the provided classpath).
- A single services image is enough for now. Other ECS roles (embedding workers and so on) are not defined by the spec as separate modules.
- A Dockerfile at docker/services/ is in my territory (`docker/**`).

RISKS:
- docker build success is unverified, since docker is not installed.
- The ENTRYPOINT uses `-jar`, so the services project needs a mainClass. service-engineer must set `assembly / mainClass` or a Main-Class manifest entry in a later build-engineer request. Until a main class exists, the image would not start.
- MergeStrategy.first can hide a conflicting duplicate class once real dependencies arrive. Revisit on the first real dependency addition.
- Not done by design: no compose file, no storage jar, nothing under modules/** or tests/**.
- State left: target/jobs/*.jar exist (git-ignored). The marker is touched. Nothing is staged or committed.
- Some pre-existing long build.sbt lines are scalafmt-formatted code, not comments.

MANUAL ACTION REQUIRED: none. (The human may run `sbt dockerLocal` on a machine with Docker to confirm the image builds.)
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: T5/T6 (source and test root directories by their owners), then code review of phase 2.

---
Orchestrator replay (2026-11-20 04:51 CST), `source toolchain/env.sh && sbt -batch check`:
`[info] markTestRun: 9 project test runs passed, touched .../.claude/.last-test-run`,
marker mtime `2026-11-20 04:51:19`.
