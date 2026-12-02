#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
python=${PYTHON:-python3}
"$python" -m unittest discover -s tests
apis=$("$python" scripts/validate.py)
test -n "$apis"
for api in $apis; do
  for env in dev uat training preprod prod; do
    bash scripts/build.sh "$api" "$env" "build/check/$env/$api"
  done
done
for script in scripts/*.sh; do bash -n "$script"; done
