#!/usr/bin/env bash
# Shared Jenkins entry point for merge checks, scoped previews and immutable builds.
set -euo pipefail
cd "$(dirname "$0")/.."
python=${PYTHON:-python3}
export DECK_ANALYTICS=false

case "${1:-}" in
  scan)
    gitleaks version | grep -Eq '^8\.30\.1$' || { echo 'Expected Gitleaks 8.30.1' >&2; exit 2; }
    mkdir -p evidence/security
    gitleaks dir . --redact --no-banner --report-format json --report-path evidence/security/gitleaks.json
    ;;
  validate)
    source scripts/use-deck.sh
    "$python" -m unittest discover -s tests
    "$python" scripts/build.py validate
    for script in scripts/*.sh; do bash -n "$script"; done
    ;;
  render|package)
    source scripts/use-deck.sh
    exec "$python" scripts/build.py "$@"
    ;;
  *) echo 'Usage: check.sh scan | validate | render API ENV DIR | package REF API DIR' >&2; exit 2 ;;
esac
