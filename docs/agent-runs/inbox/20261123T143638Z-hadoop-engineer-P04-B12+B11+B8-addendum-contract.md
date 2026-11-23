# J04 author-work input inventory

This supplements the original J01 and J04 contract for P04-T10.
The Scala and CLI arguments are unchanged.
With an author-work selection, Hadoop lists the index and works separately under
its normal text-input recursion, glob and path-filter settings.
Every listed file must have a unique identity across both input roles.
A directory and one of its children, overlapping globs, or paths that resolve to
the same file are refused before either stage considers cached output.
Local file identity follows symlinks and recognizes hard links when the filesystem
reports file keys.
S3 connector scheme aliases use bucket and key identity.
Other filesystems use Hadoop's resolved path.
Disjoint selections and equivalent descriptions of the same file inventory remain
valid.

Both opt-in manifests include `authorWorkInventoryVersion=1` in the run identity.
That parameter prevents reuse of outputs created before overlap validation.
The caller still fingerprints the same immutable file inventory used by Hadoop.

The red fixture used one J03 index and a two-part normalized work directory.
With a subject cap of two, a directory plus its child yielded eight subject inputs,
three author bindings, one oversized subject and one candidate on a fresh run.
The warm call skipped and returned the two existing candidates for the same
fingerprint.
The repaired driver refused that overlap for both fresh and warm output locations.
It also refused overlap via a glob, a symbolic link, a hard link or both input roles.
The warmed directory replay with two explicit paths skipped.
The cold disjoint glob and explicit path selection retained the same run ID and
logical output as the directory selection.
Its subject stage accepted seven inputs with two bindings, two verified assertions
and one deferral.
The identifier stage accepted four entries and wrote one work candidate and one
researcher candidate.
