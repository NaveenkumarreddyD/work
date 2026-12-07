# Source from Bash on a trusted agent. Prefer its pinned tool, else use a job-local download.
if ! command -v deck >/dev/null 2>&1; then
    if [[ $(uname -s) != Linux || $(uname -m) != x86_64 ]]; then
        echo 'Install pinned decK on this agent architecture' >&2
        return 1
    fi
    deck_tools="$PWD/build/.tools"
    mkdir -p "$deck_tools"
    if [[ ! -x "$deck_tools/deck" ]]; then
        (
            set -eu
            scratch=$(mktemp -d "$deck_tools/install.XXXXXXXX") || exit 1
            trap 'rm -rf "$scratch"' EXIT
            cd "$scratch" || exit 1
            curl -fsSL --retry 3 -o deck.tar.gz https://github.com/Kong/deck/releases/download/v1.70.0/deck_1.70.0_linux_amd64.tar.gz || exit 1
            echo '699efa3af4d00f7ab697a5cbb6d08cf349bf0f3840f9f087a4bf93679988ebf0  deck.tar.gz' | sha256sum -c - || exit 1
            tar -xzf deck.tar.gz || exit 1
            mv deck "$deck_tools/deck"
        ) || return 1
    fi
    export PATH="$deck_tools:$PATH"
fi
deck version | grep -Eq 'v1\.70\.0([[:space:]]|$)' || { echo 'Expected decK v1.70.0' >&2; return 1; }
