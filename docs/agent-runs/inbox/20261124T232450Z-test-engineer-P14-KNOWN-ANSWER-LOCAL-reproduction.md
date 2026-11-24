# Local DBLP producer-to-packaged API proof

Run from `/Users/talha/dev/ScholarChain-t1` with the pinned JDK and existing test
dependency classpath exports.
The replay reruns the real bounded Hadoop driver, publication and Spark CLI in the
existing workflow fixture, using the exact local Hadoop and Spark assemblies from
the clean `4dd7b997eaea48562c3204bf4a68a668e36763b1` package.
The Hadoop publication stand-in writes to a temporary local directory.
The subclass prevents a redundant shared sbt run and retains the successful export.
It leaves the existing tampered-J09 assertion in place.

```sh
source toolchain/env.sh
export SC_TERRAFORM=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools/terraform
export SC_RUN_SPARK_REPLAY=1
python3 -B - <<'PY'
import shutil
import unittest

from scripts.tests.test_bounded_workflow_render import BoundedWorkflowRenderTest, ROOT

artifacts = (ROOT.parent / 'ScholarChain-release' / 'scripts' / 'target' / 'release'
             / '4dd7b997eaea48562c3204bf4a68a668e36763b1' / 'jobs')
expected = {
    'hadoop-0.1.0-SNAPSHOT.jar': (
        '093ba8dc853a76ae29372788c3cc84b3f32ce2456dba0694f4969f0f38706f97'),
    'sparkAnalytics-0.1.0-SNAPSHOT.jar': (
        'c9bd906115ea839592feeecaf179996d357bc3cdf46f0da82bdb3ccc42375687'),
}
for name, digest in expected.items():
    assert BoundedWorkflowRenderTest.sha(artifacts / name) == digest

class PrebuiltReplay(BoundedWorkflowRenderTest):
    def job_classpath(self, module, jar, fixture):
        self.fixture = fixture
        return super().job_classpath(module, artifacts / jar.name, fixture)

    def run_local(self, args, timeout, *, env=None, expected_failure=None):
        if args[0] == str(ROOT / 'scripts/locked-check.sh'):
            return 'Using exact prebuilt Hadoop and Spark job jars, no shared sbt'
        result = super().run_local(args, timeout, env=env,
                                   expected_failure=expected_failure)
        if '--publish-root' in args and expected_failure is None:
            base = self.fixture / 's3/fixture-graph/pipeline-work/replay/spark'
            publication, = base.glob('run_id=*/window=1989-2026')
            retained = (ROOT / 'target/p14-known-answer-v4' / publication.parent.name
                        / publication.name)
            shutil.copytree(publication, retained)
            print(f'RETAINED_PUBLICATION={retained}', flush=True)
        return result

case = 'test_rendered_spark_command_replays_a_real_hadoop_export'
suite = unittest.TestSuite([PrebuiltReplay(case)])
assert unittest.TextTestRunner(verbosity=2).run(suite).wasSuccessful()
PY
```

Use a fresh output path for another producer replay if the export already exists.
The receiver command is safe to rerun on the existing sealed bytes.
Use the rebuilt service assembly that verifies the selected snapshot manifest.

```sh
source toolchain/env.sh
sample_run=target/p14-known-answer-v4/run_id=f3b4907d754a7b0c69d015d4c9e3ec8f
python3 -B tests/integration/known_answer_sample.py \
  --publication "$sample_run/window=1989-2026" \
  --java "$JAVA_HOME/bin/java" --jar target/services/services-0.1.0-SNAPSHOT.jar
```

## Observed results

- Sample SHA-256 `60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f`.
- Service SHA-256 `6bca8e37373387a61d415943c7df15945dd21018ff76653199fd5fc9f3017cea`.
- Spark run `run:f3b4907d754a7b0c69d015d4c9e3ec8f` and snapshot `snapshot:dblp:sample`.
- Query `query:b51757f270b8abe1929c799a692c1361`.
- For `researcher:sc1:1972891afc9f74a563866987a176d6fb`, the verified metric citation
  `evidence:e39e43140eb7f023774a9d27756a60ac` resolved via both packaged roles.
- Its provenance is `researcher-graph-analytics-v1` for the Spark run above.
  The citation source locator contains the `fixture-graph` S3 URI at
  `pipeline-work/replay/spark/run_id=f3b4907d754a7b0c69d015d4c9e3ec8f/`
  followed by `window=1989-2026/replay/runtime-metrics/part-00000`.
- The receiver loaded 1,264,554 bytes of checksum-verified publication data into
  its loopback fixture and verified eight public claims of seven distinct coauthors.

The model stand-in echoed the supplied authoritative claims verbatim.
The S3 stand-in served the sealed export and DynamoDB held records in memory.
Both HTTP roles ran the assembled service JAR.
Managed services and deployed model behavior remain unverified.
