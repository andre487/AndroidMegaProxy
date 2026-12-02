import hashlib
import json
import os
import pathlib
import subprocess
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).resolve().parents[1] / "resume-release-upload.sh"


class ResumeReleaseUploadTest(unittest.TestCase):
    def test_preflight_before_uploading_only_missing_assets(self):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            gh = root / "gh"
            gh.write_text(
                '#!/bin/sh\ncase "$2" in\n'
                "view) cat assets.json ;;\n"
                'upload) printf "%s\\n" "$@" > upload ;;\n'
                "*) exit 1 ;;\nesac\n"
            )
            gh.chmod(0o755)
            files = ["app.apk", "SHA256SUMS"]
            digest = "sha256:" + hashlib.sha256(b"contents").hexdigest()
            for name in files:
                (root / name).write_bytes(b"contents")

            def run(assets):
                (root / "assets.json").write_text(json.dumps({"assets": assets}))
                return subprocess.run(
                    [SCRIPT, "v1", *files],
                    cwd=root,
                    env={
                        **os.environ,
                        "PATH": directory + os.pathsep + os.environ["PATH"],
                        "GITHUB_REPOSITORY": "owner/repo",
                    },
                    capture_output=True,
                    text=True,
                    check=False,
                )

            assets = [
                {"name": name, "digest": digest, "state": "uploaded"} for name in files
            ]
            upload = root / "upload"
            for invalid in (None, "sha256:" + "0" * 64):
                result = run([{**assets[1], "digest": invalid}])
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("SHA256SUMS", result.stderr)
                self.assertFalse(upload.exists())
            self.assertEqual(run(assets).returncode, 0)
            self.assertFalse(upload.exists())
            self.assertEqual(run(assets[1:]).returncode, 0)
            self.assertEqual(
                upload.read_text().splitlines(),
                ["release", "upload", "v1", "app.apk", "--repo", "owner/repo"],
            )
