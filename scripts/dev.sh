#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
phase=${1:?phase required}
# Discard agent-level decK overrides. Use the job credential and approved CA trust.
while IFS= read -r key; do
  case "$key" in DECK_KONNECT_TOKEN|DECK_CA_CERT|DECK_CA_CERT_FILE) ;; *) unset "$key";; esac
done < <(compgen -v DECK_)
export DECK_ANALYTICS=false
source scripts/use-deck.sh
if [[ "$phase" == validate ]]; then
  gitleaks version | grep -Eq '^8\.30\.1$'
  gitleaks dir . --redact --no-banner
  python3 -m unittest discover -s tests
  python3 scripts/build.py
  exit
fi
api=${2:?API required}
[[ "$api" =~ ^[a-z][a-z0-9-]{2,62}$ ]] || exit 2
: "${DECK_KONNECT_TOKEN:?DEV credential required}"
cd "build/$api"
args=(--config ../../pipelines/deck.yaml --konnect-addr https://us.api.konghq.com --konnect-control-plane-name spire-dev)
diff_state() { deck gateway diff state.yaml --json-output "${args[@]}" > "$1"; }
case "$phase" in
  plan)
    deck gateway validate state.yaml "${args[@]}"
    diff_state plan.json
    python3 ../../scripts/plan.py plan.json
    sha256sum state.yaml plan.json > approved.sha256
    ;;
  apply)
    sha256sum -c approved.sha256
    diff_state current.json
    count=$(python3 ../../scripts/plan.py plan.json current.json)
    if [[ "$count" != 0 ]]; then
      deck gateway sync state.yaml --yes "${args[@]}" > sync.log 2>&1
      diff_state current.json
      remaining=$(python3 ../../scripts/plan.py current.json --count)
      [[ "$remaining" == 0 ]] || { echo 'Post-sync differences remain' >&2; exit 1; }
    fi
    ;;
  *) exit 2 ;;
esac
