# C24 Step 9 bounded Hadoop result receipt

`scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline` accepts the optional pair
`--result-file <fresh-local-path>`.
The destination uses native local path syntax with an existing parent directory on a
filesystem that supports hard links.
The driver requires a fresh path outside any local Hadoop stage directory.
After verification it writes a complete UTF-8 JSON file with a trailing newline and
atomically links it at the destination without replacing an existing entry.

## Version 1 schema

The root object has exactly five fields.

| Field | JSON type | Meaning |
| --- | --- | --- |
| `version` | Integer | `1` |
| `sourceSha256` | String | Verified raw DBLP input SHA-256 |
| `codeVersion` | String | Exact nonempty `--code-version` value |
| `j09ManifestSha256` | String | Identical to J09 `manifestSha256` |
| `stages` | Array | Exactly four stage objects ordered J01, J07, J08, J09 |

Each stage object has exactly six fields.

| Field | JSON type | Meaning |
| --- | --- | --- |
| `jobName` | String | Full Hadoop job name as listed in the example |
| `path` | String | Percent-encoded qualified Hadoop stage directory URI |
| `runId` | String | `run:` followed by 32 lowercase hexadecimal characters |
| `inputRunIds` | Array of strings | Ordered manifest lineage |
| `manifestSha256` | String | SHA-256 of exact `_run-manifest.json` file bytes |
| `receiptSha256` | String | SHA-256 of exact `_bounded-hadoop-receipt.json` file bytes |

All SHA-256 values contain 64 lowercase hexadecimal characters with no prefix.
The stage receipt supplies the inventory of completion metadata and named gzip parts.
An infra publisher can verify each exact file digest, then compare the stage receipt's
artifact inventory to bytes read from Hadoop.
The stage sequence and lineage have stable ordering for verified replay.

## Local fixture example

The example retains observed values and abbreviates each `path` with `...`.
Actual paths include `<output-base>/snapshot=dblp.sample/run_id=<hex>/<jobName>`.

```json
{
  "version": 1,
  "sourceSha256": "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f",
  "codeVersion": "test",
  "j09ManifestSha256": "2e5c7fbb1d4c9c444fda6263eb58e7c9601adc74975864e3b2578d1018eff59e",
  "stages": [
    {
      "jobName": "J01-dblp-extract",
      "path": "file:/.../J01-dblp-extract",
      "runId": "run:846a3b4b82de1a5d84ed676032028e54",
      "inputRunIds": [],
      "manifestSha256":
        "2d4dbef7949f7ff2a8cacf785f297a65f4b69d05f694db37b9d29b416a9cd199",
      "receiptSha256": "5ec5e75e0e2ff11cf07f082247fa0353aa995d8f4179ff0eb100fabb75e256c1"
    },
    {
      "jobName": "J07-publication-team",
      "path": "file:/.../J07-publication-team",
      "runId": "run:174ff1d3071ede3844848ade29d3eb13",
      "inputRunIds": ["run:846a3b4b82de1a5d84ed676032028e54"],
      "manifestSha256":
        "fb4f4220dec6b683262a412f4e83c4abb9f3fd2df9173d6cf97c1840caa8ad1b",
      "receiptSha256": "cec40b36872ffb68d29b4e50b9b9e5a3cc854065d1e2b702c1e4c59142f22dac"
    },
    {
      "jobName": "J08-coauthor-pair-expansion",
      "path": "file:/.../J08-coauthor-pair-expansion",
      "runId": "run:ed386ed6b7da2ff65b0d34e209eef795",
      "inputRunIds": ["run:174ff1d3071ede3844848ade29d3eb13"],
      "manifestSha256":
        "9560d2fb6769ac6d5b0dfcc243d8352fc2a6a83126ef5693d65a72df9ed5edd3",
      "receiptSha256": "82b5596a701562ab23ac69c6b5f04c199e949e072e3e100db48e6bbb21076a7c"
    },
    {
      "jobName": "J09-graph-candidate-export",
      "path": "file:/.../J09-graph-candidate-export",
      "runId": "run:91455e4c31ad3c6573ead56c8006cb14",
      "inputRunIds": [
        "run:846a3b4b82de1a5d84ed676032028e54",
        "run:174ff1d3071ede3844848ade29d3eb13",
        "run:ed386ed6b7da2ff65b0d34e209eef795"
      ],
      "manifestSha256":
        "2e5c7fbb1d4c9c444fda6263eb58e7c9601adc74975864e3b2578d1018eff59e",
      "receiptSha256": "58bef1c2094c23561bba5f8595cccf208b03c7ae2c262e408663603b5f030db1"
    }
  ]
}
```

## Fixture job graph and counters

| Job | Input / accepted / rejected | Named gzip parts |
| --- | --- | --- |
| J01 | 25 / 24 / 1 | 2 works, 2 mentions, 2 details, 1 reject |
| J07 | 24 / 24 / 0 | 2 authorship, 2 team |
| J08 | 15 / 15 / 0 | 2 pair |
| J09 | 264 / 264 / 0 | 2 each for works, mentions, authorship, teams and pairs |

J01 feeds J07, J07 feeds J08, and all three feed J09.
J01 shuffles extraction and reject JSON keyed by work or reject ID.
J07 shuffles work and reject JSON keyed by work or reject ID.
J09 shuffles typed JSON keyed by partition and record ID.
These jobs map `(LongWritable, Text)` to `(Text, Text)` and reduce to
`(NullWritable, Text)` with two reducers each in the fixture.
J08 is map-only and maps `(LongWritable, Text)` to `(NullWritable, Text)`.
J07 wrote 15 teams and 59 authorship rows.
The largest team had 8 members and contributed 28 of the 107 pairs.
There is no blocking stage in this driver.
