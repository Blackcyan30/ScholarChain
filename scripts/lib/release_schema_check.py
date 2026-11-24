# /// script
# requires-python = ">=3.10"
# dependencies = [
#   "attrs==25.4.0",
#   "jsonschema==4.25.1",
#   "jsonschema-specifications==2025.9.1",
#   "referencing==0.37.0",
#   "rpds-py==0.28.0",
#   "typing-extensions==4.15.0",
# ]
# ///

"""Validate published JSON schemas using the pinned Draft 2020-12 metaschema."""

from pathlib import Path
import sys

from jsonschema import Draft202012Validator
from jsonschema.exceptions import SchemaError

from release_tools import JSON_SCHEMA, ReleaseError, json_object, require, step


def validate(path):
    schema = json_object(path.read_bytes(), path.as_posix())
    require(schema.get("$schema") == JSON_SCHEMA and schema.get("type") == "object"
            and isinstance(schema.get("properties"), dict), f"invalid schema declaration: {path}")
    try:
        Draft202012Validator.check_schema(schema)
    except SchemaError as error:
        location = "/".join(str(part) for part in error.path)
        raise ReleaseError(f"invalid Draft 2020-12 schema: {path} at /{location}") from None


def main(paths):
    try:
        require(paths, "no published JSON schemas found")
        for path in paths:
            validate(Path(path))
    except (ReleaseError, OSError) as error:
        step(str(error) if isinstance(error, ReleaseError) else f"local I/O failed ({error.errno})")
        return 1
    step(f"validated {len(paths)} Draft 2020-12 schemas")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
