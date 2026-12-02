#!/usr/bin/env bash
set -euo pipefail

# A PR check or a successful run on an older main commit cannot qualify this APK.
gh api "repos/$GITHUB_REPOSITORY/actions/workflows/ci.yml/runs?event=push&branch=main&head_sha=$GITHUB_SHA&per_page=1" |
    jq --arg sha "$GITHUB_SHA" '.workflow_runs[0] |
        .head_sha == $sha and .head_branch == "main" and .event == "push" and
        .status == "completed" and .conclusion == "success"'
