HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: dataset-engineer
WORK ORDER: P04-T7 dataset access comparison.
FILES CREATED: this report.
FILES MODIFIED: none.
COMMANDS RUN: curl, python3, rg, sed, date.
TEST RESULTS: Anonymous curl GET - HTTP 200 for five existing or alternative sources.
VALIDATION RESULTS: On 2026-11-23 UTC, a bounded anonymous JSON request matched DOI
10.1145/2744769.2744899 and title across Crossref, OpenAlex, and Semantic Scholar.
OpenCitations returned seven reference rows for the same DOI.
Anonymous ORCID record returned HTTP 200 for 0000-0001-8274-9688.
Reuse, snapshot, size, and checksums for existing samples are in
datasets/dataset-manifest.yaml; alternative source snapshot, size, and checksums are
UNVERIFIED because no replacement dataset or snapshot was selected.
ASSUMPTIONS: Keep the committed enrichment choices and existing bounded samples.
RISKS: ORCID's official public API tutorial requires credentials, although one anonymous
request succeeded; anonymous throughput and availability remain UNVERIFIED.
OpenAlex API throughput and changes remain UNVERIFIED.
An ORCID public-data archive may require a large cloud-only scan.
Actual scale-run cost and coverage remain UNVERIFIED.
Semantic Scholar API download links for its datasets require an API key.
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: Keep OpenAlex, Crossref, ORCID and repair J02 plus identity binding.
Existing crosswalks and normalizer drafts reduce switching cost and preserve coverage.
OpenCitations is a no-token CC0 fallback for citations, but requires a new normalizer.
Official sources:
https://www.crossref.org/documentation/retrieve-metadata/rest-api/access-and-authentication
https://info.orcid.org/documentation/api-tutorials/api-tutorial-read-data-on-a-record/
https://info.orcid.org/documentation/integration-guide/working-with-bulk-data/
https://opencitations.net/accesstoken/
https://opencitations.net/
https://webflow.development.semanticscholar.org/product/api/tutorial
