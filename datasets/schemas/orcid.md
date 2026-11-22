# ORCID schema notes

Owner: dataset-engineer.
Schema version in the manifest: `orcid-record-3.0`.
Docs: [working with bulk data](https://info.orcid.org/documentation/integration-guide/working-with-bulk-data/),
[record 3.0 XSDs](https://github.com/ORCID/orcid-model/blob/master/src/main/resources/record_3.0/README.md).

## Public data file shape

- Annual release on figshare; the 2026 release `ORCID_2026_10` has 12 `tar.gz` archives.
- `ORCID_2026_10_summaries.tar.gz`: one record summary XML per iD, in folders named by
  the last three characters of the iD (per the bulk data page).
- `ORCID_2026_10_activities_{0-9,X}.tar.gz`: full activity items, grouped by the last
  character; the page calls it "a subset of the public activities".
- XML only since 2018; ORCID's conversion library turns it into JSON.
- Only data the researcher marked public is included.

## Elements that matter for ScholarChain

- `common:orcid-identifier/common:path`: the iD, bare form.
- `person:person/person:name`: `personal-details:given-names`, `family-name`,
  `credit-name`.
- `person:person/other-name:other-names`: name variants, useful for matching.
- `person:person/external-identifier:external-identifiers`: other researcher IDs.
- `activities:activities-summary/activities:employments`: affiliations with organisation
  and dates.
- `activities:activities-summary/activities:works/activities:group`: one group per work.
- `.../common:external-ids/common:external-id`: `external-id-type` (`doi`, ...) and
  `external-id-value`.

## Samples and privacy pruning

`orcid/<iD>.xml` holds 3 records fetched from `https://pub.orcid.org/v3.0/<iD>/record`
(same record_3.0 XML as the summaries file) and pruned before commit:

- removed: `history`, `preferences`, person `biography`, `emails`, `addresses`,
  `keywords`, `researcher-urls`;
- removed: activity sections `educations`, `qualifications`, `invited-positions`,
  `distinctions`, `memberships`, `services`, `fundings`, `peer-reviews`,
  `research-resources`;
- removed from each employment: `department-name`, `role-title`, `url`, `external-ids`;
- works: kept the groups whose DOI is a sample DOI plus the first 3 other groups.

Each file starts with an XML comment stating the source URL, retrieval time and what was
removed.
The pruning reduces personal data; it does not remove names or employers, which the
linkage needs.
