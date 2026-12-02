import json
import os
import pathlib
import subprocess
import tempfile
import unittest


class NightlyCiTest(unittest.TestCase):
    def test_only_completed_successful_main_push_for_candidate_qualifies(self):
        sha = "a" * 40
        run = dict(
            head_sha=sha,
            head_branch="main",
            event="push",
            status="completed",
            conclusion="success",
        )
        script = pathlib.Path(__file__).resolve().parents[1] / "nightly-ci-ready.sh"
        with tempfile.TemporaryDirectory() as directory:
            gh = pathlib.Path(directory) / "gh"
            gh.write_text(
                "#!/bin/sh\nset -eu\n"
                'test "$1" = api\n'
                'test "$2" = "repos/owner/repo/actions/workflows/ci.yml/runs?event=push&branch=main&head_sha=$GITHUB_SHA&per_page=1"\n'
                'echo "$RUNS"\n'
            )
            gh.chmod(0o755)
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
                    result = subprocess.check_output(
                        ["bash", str(script)],
                        env=dict(
                            os.environ,
                            PATH=directory + os.pathsep + os.environ["PATH"],
                            GITHUB_REPOSITORY="owner/repo",
                            GITHUB_SHA=sha,
                            RUNS=json.dumps({"workflow_runs": rows}),
                        ),
                        text=True,
                    )
                    self.assertEqual(result.strip(), expected)
