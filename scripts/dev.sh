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
  if ! command -v gitleaks >/dev/null 2>&1; then
    if [[ $(uname -s) != Linux || $(uname -m) != x86_64 ]]; then
      echo 'Automatic Gitleaks installation requires a Linux x86-64 agent' >&2
      exit 1
    fi
    mkdir -p build/.tools
    (
      scratch=$(mktemp -d build/.tools/install.XXXXXXXX)
      trap 'rm -rf "$scratch"' EXIT
      archive="$scratch/gitleaks.tar.gz"
      curl -fsSL --retry 3 -o "$archive" https://github.com/gitleaks/gitleaks/releases/download/v8.30.1/gitleaks_8.30.1_linux_x64.tar.gz
      echo "551f6fc83ea457d62a0d98237cbad105af8d557003051f41f3e7ca7b3f2470eb  $archive" | sha256sum -c -
      tar -xzf "$archive" -C "$scratch" gitleaks
      mv "$scratch/gitleaks" build/.tools/gitleaks
    )
    export PATH="$PWD/build/.tools:$PATH"
  fi
  gitleaks version | grep -Eq '^8\.30\.1$'
  gitleaks dir . --config .gitleaks.toml --redact=100 --no-banner --no-color --verbose
  exit
fi
api=${2:?API required}
[[ "$api" =~ ^[a-z][a-z0-9-]{2,62}$ ]] || exit 2
cd "build/$api"
config=(--config ../../pipelines/deck.yaml)
if [[ "$phase" != generate && "$phase" != build ]]; then
  target=(--konnect-addr "${TARGET_ADDR:?Missing validated Konnect address}" --konnect-control-plane-name "${TARGET_CP:?Missing validated control plane}")
fi
case "$phase" in
  generate) deck file openapi2kong "${config[@]}" --uuid-base "$api" --select-tag "owner-$api" -s source.yaml -o generated.yaml ;;
  build)
    deck file patch "${config[@]}" -s generated.yaml ../../components/defaults.patch.yaml environment.patch.yaml |
      deck file add-plugins plugins.yaml |
      deck file add-tags "${config[@]}" -o state.yaml "owner-$api"
    deck file lint "${config[@]}" -s state.yaml ../../governance/gateway-rules.yaml
    deck file validate state.yaml "${config[@]}" ;;
  plan)
    deck gateway validate state.yaml "${config[@]}" "${target[@]}"
    deck gateway diff state.yaml --json-output "${config[@]}" "${target[@]}" > plan.json
    sha256sum state.yaml plan.json > approved.sha256 ;;
  recheck)
    sha256sum -c approved.sha256
    deck gateway diff state.yaml --json-output "${config[@]}" "${target[@]}" > current.json ;;
  sync)
    sha256sum -c approved.sha256
    deck gateway sync state.yaml --yes "${config[@]}" "${target[@]}" > sync.log 2>&1
    deck gateway diff state.yaml --json-output "${config[@]}" "${target[@]}" > after.json ;;
  *) exit 2 ;;
esac
