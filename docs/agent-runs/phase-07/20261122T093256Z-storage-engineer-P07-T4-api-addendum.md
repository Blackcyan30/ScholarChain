# P07-T4 review repair round 3

Run manifest input snapshot and run IDs are written as distinct sorted lists.
This follows `StableIds.runId`, which treats both input lists as sets for identity.
For a coauthor edge whose distinct representative work count equals the joint
publication count, the earliest and latest supporting work years must match the
edge's first and last collaboration years.
For a partial representative set, each known work year must still be within that
interval and the selected window.
