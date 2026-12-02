#!/usr/bin/env bash
set -euo pipefail

ready=$(bash scripts/nightly-ci-ready.sh)
[[ "$ready" == true ]] || { echo "Main CI no longer qualifies $GITHUB_SHA" >&2; exit 1; }
version=$(sed -nE 's/^[[:space:]]*versionName = "([0-9.]+)"$/\1/p' app/build.gradle.kts)
[[ -n "$version" ]]
blob=$(jq -n --arg version "$version-n$HEIGHT" --arg sha "$GITHUB_SHA" \
  --arg published "$(date -u +%F)" --arg run "$GITHUB_RUN_ID" \
  '{version:$version, sha:$sha, published:$published, run:$run}' | git hash-object -w --stdin)
notes=$(git hash-object -w "$RUNNER_TEMP/CHANGELOG.md")
tree=$(printf '100644 blob %s\tnightly.json\n100644 blob %s\tCHANGELOG.md\n' "$blob" "$notes" | git mktree)
parents=()
previous=refs/remotes/origin/published/github-nightly
if git show-ref --verify --quiet "$previous"; then parents=(-p "$previous"); fi
commit=$(git -c user.name=github-actions -c user.email=github-actions@users.noreply.github.com \
  commit-tree "$tree" "${parents[@]}" -m "Publish Nightly $GITHUB_SHA")
git push origin "$commit:refs/heads/published/github-nightly"
cat "$RUNNER_TEMP/CHANGELOG.md" >> "$GITHUB_STEP_SUMMARY"
echo >> "$GITHUB_STEP_SUMMARY"
echo "Signed Nightly APKs are available in [this run's artifacts]($GITHUB_SERVER_URL/$GITHUB_REPOSITORY/actions/runs/$GITHUB_RUN_ID#artifacts) for 30 days." >> "$GITHUB_STEP_SUMMARY"
