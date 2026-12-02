#!/usr/bin/env bash
# Complete an existing release without deleting assets that users already download.
set -euo pipefail

tag=$1
shift
assets=$(gh release view "$tag" --repo "$GITHUB_REPOSITORY" --json assets)
missing=()
for file in "$@"; do
    name=${file##*/}
    match=$(jq -c --arg name "$name" '[.assets[] | select(.name == $name)]' <<< "$assets")
    if [[ "$match" == '[]' ]]; then
        missing+=("$file")
        continue
    fi
    digest=$(sha256sum < "$file")
    if ! jq -e --arg digest "sha256:${digest%% *}" \
        'length == 1 and .[0].state == "uploaded" and .[0].digest == $digest' <<< "$match" >/dev/null; then
        echo "Published asset differs or cannot be verified: $name" >&2
        exit 1
    fi
done

if (( ${#missing[@]} )); then
    gh release upload "$tag" "${missing[@]}" --repo "$GITHUB_REPOSITORY"
fi
