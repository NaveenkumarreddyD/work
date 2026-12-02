"""Check OpenAPI operations against exact and parameterized decK route paths."""
import argparse
import re
from pathlib import Path

import yaml


HTTP_METHODS = {"get", "post", "put", "patch", "delete", "head", "options", "trace"}


def check_routes(contract, state):
    expected = {
        (method.upper(), re.sub(r"\{[^{}]+\}", "{}", path))
        for path, operations in contract["paths"].items()
        for method in operations if method in HTTP_METHODS
    }
    actual = set()
    for service in state["services"]:
        for route in service.get("routes", []):
            for path in route.get("paths", []):
                # openapi2kong emits end-anchored regex paths and named segment captures.
                if path.startswith("~") and path.endswith("$"):
                    template = re.sub(r"\(\?<\w+>\[\^#\?/\]\+\)", "{}", path[1:-1])
                    actual.update((method, template) for method in route.get("methods", []))
    missing = expected - actual
    if not expected or missing:
        details = ", ".join(f"{m} {p}" for m, p in sorted(missing))
        raise ValueError(f"Missing generated routes: {details or 'contract has no operations'}")
    return len(expected)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("contract", type=Path)
    parser.add_argument("state", type=Path)
    args = parser.parse_args()
    try:
        count = check_routes(yaml.safe_load(args.contract.read_text()),
                             yaml.safe_load(args.state.read_text()))
    except ValueError as exc:
        parser.exit(1, f"{exc}\n")
    print(f"Verified {count} documented operations in the generated Kong routes.")
