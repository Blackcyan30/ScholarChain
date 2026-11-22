# P08-T2 Unicode whitespace repair

This updates `20261122T102412Z-rag-engineer-P08-T2-api-addendum.md`.

Blank text consists solely of code points with the Unicode `White_Space` property.
Normalization, rendered chunk filtering and retrieval rehydration use this rule.
It includes U+0085 NEXT LINE, nonbreaking spaces and other Unicode separators.
The lossless splitter preserves the NFC form, including canonical spacing changes.
Rendered chunks omit blank slices and preserve the original split indices.
Combining marks and supplementary characters remain valid content.
The core U+001F restriction still applies before NFC normalization.
