#!/usr/bin/env bash
# Run in the tested Git checkout with the trusted signing key available on the agent.
set -euo pipefail
fail() { echo "$1" >&2; exit 1; }
tag=${1:?release tag required}
commit=${2:?DEV commit required}
[[ "$tag" =~ ^kong-v[0-9]+\.[0-9]+\.[0-9]+(-rc[0-9]+)?$ && "$commit" =~ ^[0-9a-f]{40}$ ]] || fail 'Invalid release version or DEV commit'
[[ $(git rev-parse HEAD) == "$commit" ]] || fail 'Checkout differs from DEV commit'
git merge-base --is-ancestor "$commit" refs/remotes/origin/main
ref="refs/tags/$tag"
# Retries may reuse a signed tag only if it still refers to the same DEV commit.
remote=$(git ls-remote --refs origin "$ref")
if [[ -n "$remote" ]]; then
  git fetch --no-tags origin "$ref"
  [[ $(git rev-parse "FETCH_HEAD^{commit}") == "$commit" ]] || fail 'Release tag already belongs to a different commit'
  git verify-tag FETCH_HEAD
  if git show-ref --verify --quiet "$ref"; then
    [[ $(git rev-parse "$ref") == "$(git rev-parse FETCH_HEAD)" ]] || fail 'Local and remote tag objects differ'
  else
    git fetch --no-tags origin "$ref:$ref"
  fi
else
  git tag -s -m "DEV verified release $tag" "$tag" "$commit"
fi
[[ $(git rev-parse "$ref^{commit}") == "$commit" ]] || fail 'Tag does not identify the deployed commit'
git verify-tag "$ref"
git push origin "$ref:$ref"
