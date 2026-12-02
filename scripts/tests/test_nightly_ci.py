import json
import os
import pathlib
import subprocess
import tempfile
import unittest
import urllib.parse

SCRIPTS = pathlib.Path(__file__).resolve().parents[1]
INDEX = "refs/heads/published/github-nightly"


class NightlyCiTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = pathlib.Path(temp.name)
        self.repo = self.root / "checkout"
        self.repo.mkdir()
        (self.repo / "scripts").symlink_to(SCRIPTS, target_is_directory=True)
        self.args = self.root / "gh-args"
        self.output = self.root / "outputs"
        self.env = dict(
            os.environ,
            PATH=temp.name + os.pathsep + os.environ["PATH"],
            GITHUB_REPOSITORY="owner/repo",
            GITHUB_REF="refs/heads/main",
            GITHUB_RUN_ATTEMPT="1",
            GITHUB_RUN_ID="42",
            GITHUB_SERVER_URL="https://github.com",
            GITHUB_OUTPUT=str(self.output),
            GITHUB_STEP_SUMMARY=str(self.root / "summary"),
            RUNNER_TEMP=temp.name,
            GH_ARGS=str(self.args),
        )
        gh = self.root / "gh"
        gh.write_text(
            '#!/bin/sh\nprintf "%s\\n" "$@" > "$GH_ARGS"\nprintf "%s\\n" "$RUNS"\n'
        )
        gh.chmod(0o755)

    def script(self, name, check=True):
        return subprocess.run(
            ["bash", str(SCRIPTS / name)],
            cwd=self.repo,
            env=self.env,
            text=True,
            capture_output=True,
            check=check,
        )

    def ci_run(self, sha, **changes):
        run = dict(
            head_sha=sha,
            head_branch="main",
            event="push",
            status="completed",
            conclusion="success",
        )
        return run | changes

    def runs(self, *rows):
        self.env["RUNS"] = json.dumps({"workflow_runs": rows})

    def test_only_completed_successful_main_push_for_candidate_qualifies(self):
        sha = "a" * 40
        self.env["GITHUB_SHA"] = sha
        run = self.ci_run(sha)
        for rows, expected in [
            ([run], "true"),
            ([], "false"),
            ([dict(run, conclusion="failure"), run], "false"),
            ([dict(run, status="in_progress", conclusion=None)], "false"),
            ([dict(run, head_sha="b" * 40)], "false"),
            ([dict(run, head_branch="other")], "false"),
            ([dict(run, event="pull_request")], "false"),
        ]:
            with self.subTest(rows=rows):
                self.runs(*rows)
                self.assertEqual(
                    self.script("nightly-ci-ready.sh").stdout.strip(), expected
                )
        command, endpoint = self.args.read_text().splitlines()
        url = urllib.parse.urlsplit(endpoint)
        self.assertEqual(command, "api")
        self.assertEqual(url.path, "repos/owner/repo/actions/workflows/ci.yml/runs")
        self.assertEqual(
            urllib.parse.parse_qs(url.query),
            {
                "event": ["push"],
                "branch": ["main"],
                "head_sha": [sha],
                "per_page": ["1"],
            },
        )

    def git(self, *args):
        return subprocess.check_output(
            ["git", *args], cwd=self.repo, text=True, stderr=subprocess.PIPE
        ).strip()

    def plan(self):
        self.output.write_text("")
        self.script("plan-nightly.sh")
        return dict(line.split("=", 1) for line in self.output.read_text().splitlines())

    def test_plan_and_publish_keep_previous_index_until_next_eligible_build(self):
        origin = self.root / "remote.git"
        self.git("init", "--bare", str(origin))
        self.git("init", "-b", "main")
        self.git("config", "user.name", "Test")
        self.git("config", "user.email", "test@example.invalid")
        self.git("remote", "add", "origin", str(origin))
        (self.repo / "app").mkdir()
        (self.repo / "app/build.gradle.kts").write_text('versionName = "1.5.2"\n')
        self.git("add", "app/build.gradle.kts")
        self.git("commit", "-m", "Initial")
        first = self.git("rev-parse", "HEAD")
        self.env["GITHUB_SHA"] = first
        # Control the UTC day so this test also works across midnight.
        date = self.root / "date"
        date.write_text('#!/bin/sh\ntest "$*" = "-u +%F" || exit 1\necho "$TEST_DAY"\n')
        date.chmod(0o755)
        self.env["TEST_DAY"] = "2026-12-01"
        self.runs(self.ci_run(first))
        first_plan = self.plan()
        self.assertEqual((first_plan["height"], first_plan.get("build")), ("1", "true"))
        self.env["HEIGHT"] = first_plan["height"]
        (self.root / "CHANGELOG.md").write_text("Nightly changes\n")
        self.script("publish-nightly-index.sh")
        old_index = self.git("--git-dir", str(origin), "rev-parse", INDEX)
        manifest = json.loads(
            self.git("--git-dir", str(origin), "show", f"{INDEX}:nightly.json")
        )
        self.assertEqual(
            (
                manifest["sha"],
                manifest["version"],
                manifest["published"],
                manifest["run"],
            ),
            (first, "1.5.2-n1", self.env["TEST_DAY"], "42"),
        )
        self.assertEqual(
            self.git("--git-dir", str(origin), "show", f"{INDEX}:CHANGELOG.md"),
            "Nightly changes",
        )

        self.env["TEST_DAY"] = "2026-12-02"
        self.assertNotEqual(
            self.plan().get("build"), "true"
        )  # Same SHA on a later day.
        self.git("commit", "--allow-empty", "-m", "Second")
        second = self.git("rev-parse", "HEAD")
        self.env["GITHUB_SHA"] = second
        self.runs(self.ci_run(second))
        self.env["TEST_DAY"] = "2026-12-01"
        self.assertNotEqual(
            self.plan().get("build"), "true"
        )  # New SHA on the publication day.
        self.env["TEST_DAY"] = "2026-12-02"
        self.runs(self.ci_run(second, conclusion="failure"))
        self.assertNotEqual(self.plan().get("build"), "true")
        self.runs(self.ci_run(second))
        next_plan = self.plan()
        self.assertEqual(
            (next_plan["previous"], next_plan["height"], next_plan.get("build")),
            (first, "2", "true"),
        )
        self.env["HEIGHT"] = next_plan["height"]
        self.runs(self.ci_run(second, status="in_progress", conclusion=None))
        self.assertNotEqual(
            self.script("publish-nightly-index.sh", check=False).returncode, 0
        )
        self.assertEqual(
            self.git("--git-dir", str(origin), "rev-parse", INDEX), old_index
        )
        self.runs(self.ci_run(second))
        self.script("publish-nightly-index.sh")
        self.assertEqual(
            self.git("--git-dir", str(origin), "rev-parse", INDEX + "^"), old_index
        )
        self.assertEqual(
            json.loads(
                self.git("--git-dir", str(origin), "show", f"{INDEX}:nightly.json")
            )["sha"],
            second,
        )
