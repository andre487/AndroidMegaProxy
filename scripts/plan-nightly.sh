#!/usr/bin/env bash
set -euo pipefail

[[ "$GITHUB_REF" == refs/heads/main && "$GITHUB_RUN_ATTEMPT" == 1 ]] || exit 0
previous=refs/remotes/origin/published/github-nightly
if git show-ref --verify --quiet "$previous"; then
  manifest=$(git show "$previous:nightly.json")
  published=$(jq -er .sha <<< "$manifest")
  [[ "$published" != "$GITHUB_SHA" ]] || exit 0
  git merge-base --is-ancestor "$published" "$GITHUB_SHA"
  published_at=$(jq -er .published <<< "$manifest")
  [[ ${published_at:0:10} != "$(date -u +%F)" ]] || exit 0
  echo "previous=$published" >> "$GITHUB_OUTPUT"
fi
ready=$(bash scripts/nightly-ci-ready.sh)
if [[ "$ready" != true ]]; then
  echo "Waiting for successful main push CI for $GITHUB_SHA" >> "$GITHUB_STEP_SUMMARY"
  exit 0
fi
echo "height=$(git rev-list --first-parent --count HEAD)" >> "$GITHUB_OUTPUT"
echo "build=true" >> "$GITHUB_OUTPUT"
