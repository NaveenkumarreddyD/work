#!/usr/bin/env bash
set -euo pipefail
export DECK_ANALYTICS=false
source "$(dirname "$0")/use-deck.sh"
exec "${PYTHON:-python3}" "$(dirname "$0")/build.py" "$@"
