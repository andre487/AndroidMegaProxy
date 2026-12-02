#!/usr/bin/env python3
"""Select CI from the last successful ancestor check; unknown paths conservatively run every suite."""

import argparse
import json
import os
import re
import subprocess
import sys
from pathlib import Path, PurePosixPath

from ci_history import successful_baselines

SUITES = ("android", "native", "python", "emulator26", "emulator35")


def classify(paths):
    selected = set()
    for path in paths:
        # Markdown packaged in the app is runtime content, unlike repository docs.
        if path.startswith(("app/src/main/assets/", "app/src/main/res/")):
            selected.add("android")
        elif (
            PurePosixPath(path).suffix.lower() == ".md"
            or path.startswith(("docs/", "fastlane/metadata/", ".vscode/"))
            or path in ("LICENSE", ".gitignore", ".gitattributes")
        ):
            continue
        elif path.startswith(".github/") or path in (
            "manage.py",
            "pyproject.toml",
            "uv.lock",
            ".python-version",
            "scripts/ci_changes.py",
            "scripts/ci_history.py",
        ):
            selected.update(SUITES)
        elif path.startswith("native/"):
            selected.add("native")
            if not path.endswith("_test.go"):
                selected.add("android")
        elif path == "scripts/android_device_tests.py":
            selected.update(("python", "emulator26", "emulator35"))
        elif path in (
            "scripts/nightly-ci-ready.sh",
            "scripts/plan-nightly.sh",
            "scripts/publish-nightly-index.sh",
        ) or path.endswith(".py"):
            selected.add("python")
        elif (
            path.startswith(("app/", "gradle/"))
            or path.endswith((".gradle", ".gradle.kts"))
            or path in ("gradlew", "gradlew.bat", "gradle.properties")
        ):
            selected.add("android")
        elif path.startswith("scripts/") and path.endswith(".sh"):
            selected.add("android")
        else:
            selected.update(SUITES)
    if "android" in selected:
        selected.update(("emulator26", "emulator35"))
    return {suite: suite in selected for suite in SUITES}


def changed_files(base, head, pull_request=True):
    if not all(re.fullmatch(r"[0-9a-f]{40}|[0-9a-f]{64}", sha) for sha in (base, head)):
        raise RuntimeError("Expected full base and head commit SHAs")
    if not base.strip("0"):
        return None  # Initial push has no reliable comparison point: run everything.
    commits = [f"{base}...{head}"] if pull_request else [base, head]
    try:
        output = subprocess.run(
            ["git", "diff", "--name-only", "--no-renames", "-z", *commits, "--"],
            capture_output=True,
            check=True,
            timeout=60,
        ).stdout
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
        raise RuntimeError(
            "Could not compute the full diff; CI scope must not be skipped"
        ) from None
    # --no-renames includes both paths when a code file moves into a docs-only directory.
    return [
        name.decode("utf-8", errors="surrogateescape")
        for name in output.split(b"\0")
        if name
    ]


def select_suites(base, head, pull_request=True, baselines=None, force_all=False):
    if force_all:
        return {suite: True for suite in SUITES}, {
            suite: {"base": base, "run_id": None, "changed_files": None}
            for suite in SUITES
        }
    baselines = baselines or {}
    result = {}
    details = {}
    fallback = changed_files(base, head, pull_request)
    for suite in SUITES:
        previous = baselines.get(suite)
        paths = changed_files(previous["sha"], head, False) if previous else fallback
        result[suite] = paths is None or classify(paths)[suite]
        details[suite] = {
            "base": previous["sha"] if previous else base,
            "run_id": previous["run_id"] if previous else None,
            "changed_files": len(paths) if paths is not None else None,
        }
    return result, details


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True)
    parser.add_argument("--head", required=True)
    parser.add_argument(
        "--push",
        action="store_true",
        help="Run all suites for push CI (the workflow only accepts pushes to main)",
    )
    parser.add_argument(
        "--history",
        action="store_true",
        help="Reuse successful ancestor checks for this PR",
    )
    parser.add_argument(
        "--run-attempt",
        type=int,
        default=1,
        help="GitHub run attempt; rerunning change scope forces all suites",
    )
    parser.add_argument("--github-output", type=Path)
    parser.add_argument("--summary", type=Path)
    args = parser.parse_args()
    if args.run_attempt < 1:
        parser.error("--run-attempt must be positive")
    release_pr = bool(
        re.fullmatch(
            r"release/v(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)",
            os.environ.get("PR_BRANCH", ""),
        )
    )
    force_all = args.push or args.run_attempt > 1 or release_pr
    try:
        baselines = {}
        if args.history and not args.push and not force_all:
            try:
                baselines = successful_baselines(
                    os.environ["GITHUB_REPOSITORY"],
                    os.environ["PR_BRANCH"],
                    int(os.environ["PR_NUMBER"]),
                    args.base,
                    args.head,
                    int(os.environ["GITHUB_RUN_ID"]),
                )
            except (
                RuntimeError,
                OSError,
                ValueError,
                KeyError,
                TypeError,
                subprocess.TimeoutExpired,
            ):
                print(
                    "Check history unavailable; using the full PR diff", file=sys.stderr
                )
        result, details = select_suites(
            args.base, args.head, not args.push, baselines, force_all
        )
        print(json.dumps({**result, "forced": force_all, "comparisons": details}))
        if args.github_output:
            with args.github_output.open("a") as output:
                for suite, enabled in result.items():
                    output.write(f"{suite}={str(enabled).lower()}\n")
        if args.summary:
            with args.summary.open("a") as summary:
                summary.write("## CI change scope\n\n")
                for suite, enabled in result.items():
                    detail = details[suite]
                    origin = (
                        (
                            "push CI (change filtering disabled)"
                            if args.push
                            else (
                                "release PR (change filtering disabled)"
                                if release_pr
                                else "full CI rerun (change filtering disabled)"
                            )
                        )
                        if force_all
                        else (
                            f"successful run {detail['run_id']}"
                            if detail["run_id"]
                            else (
                                "full PR diff (no reusable success)"
                                if not args.push
                                else "push endpoints"
                            )
                        )
                    )
                    summary.write(
                        f"- {suite}: {'run' if enabled else 'skip'}; {origin}; "
                        f"`{detail['base'][:12]}` → `{args.head[:12]}`\n"
                    )
        return 0
    except RuntimeError as error:
        print(str(error), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
