# P07-T4 review repair round 5

`GraphBatch` rejects multiple `COAUTHORED_WITH` graph edges that reference the same
Spark coauthor edge ID, even when their graph edge IDs differ.
It indexes work IDs and AUTHORED researcher/work pairs once, then looks up each
referenced supporting work and its two authorships.
Expected lookup work is linear in the number of graph input records plus referenced
support records, assuming expected constant-time hash map and set operations.
