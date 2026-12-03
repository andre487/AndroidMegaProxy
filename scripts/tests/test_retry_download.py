import os
import pathlib
import subprocess
import tempfile
import unittest

RETRY = pathlib.Path(__file__).resolve().parents[1] / "retry-download.sh"
NETWORK_ERROR = "reading https://sum.golang.org/tile/8/0/x221/178: stream error: stream ID 1179; INTERNAL_ERROR; received from peer"


class DownloadRetryTest(unittest.TestCase):
    def run_command(self, name, message, failures):
        with tempfile.TemporaryDirectory() as directory:
            root = pathlib.Path(directory)
            command = root / name
            command.write_text(
                "#!/bin/sh\necho run >> attempts\n"
                'if [ "$(wc -l < attempts)" -le "$FAILURES" ]; then\n'
                '  echo "$MESSAGE" >&2\n  exit 23\nfi\n'
            )
            command.chmod(0o755)
            sleep = root / "sleep"
            sleep.write_text('#!/bin/sh\necho "$1" >> delays\n')
            sleep.chmod(0o755)
            result = subprocess.run(
                [RETRY, command],
                cwd=root,
                env=dict(
                    os.environ,
                    PATH=f"{root}:{os.environ['PATH']}",
                    MESSAGE=message,
                    FAILURES=str(failures),
                ),
                capture_output=True,
            )
            delays = root / "delays"
            return (
                result.returncode,
                (root / "attempts").read_text().count("run"),
                delays.read_text().split() if delays.exists() else [],
            )

    def test_go_transport_failure_recovers_or_preserves_final_error(self):
        self.assertEqual(
            self.run_command("gomobile", NETWORK_ERROR, 2), (0, 3, ["2", "4"])
        )
        self.assertEqual(
            self.run_command("gomobile", NETWORK_ERROR, 5), (23, 4, ["2", "4", "8"])
        )

    def test_gradle_dependency_rate_limit_uses_exponential_backoff(self):
        failure = (
            "* What went wrong:\n> Could not resolve all artifacts for configuration 'classpath'.\n"
            "   > Could not GET 'https://repo.maven.apache.org/maven2/example.pom'. "
            "Received status code 429 from server: Too Many Requests\n* Try:"
        )
        self.assertEqual(self.run_command("gradlew", failure, 2), (0, 3, ["2", "4"]))
        self.assertEqual(
            self.run_command("gradlew", failure, 4), (23, 4, ["2", "4", "8"])
        )
        test_failure = "* What went wrong:\n> There were failing tests.\n* Try:"
        for message in (
            failure.replace("429", "404"),
            failure.replace(
                "* Try:",
                "   > Could not HEAD 'https://example.org/file'. Received status code 403 from server: Forbidden",
            ),
            failure + "\n" + test_failure,
            test_failure + "\nGET https://example.org: 429 Too Many Requests",
        ):
            with self.subTest(message=message):
                self.assertEqual(self.run_command("gradlew", message, 1), (23, 1, []))

    def test_sdk_download_has_one_retry(self):
        self.assertEqual(
            self.run_command(
                "sdkmanager", "java.net.SocketTimeoutException: Read timed out", 5
            ),
            (23, 2, ["2"]),
        )

    def test_persistent_errors_fail_immediately(self):
        for message in (
            NETWORK_ERROR + "\nchecksum mismatch",
            "error: undefined symbol",
            "reading https://proxy.golang.org/example: 404 Not Found",
        ):
            with self.subTest(message=message):
                self.assertEqual(self.run_command("gomobile", message, 1), (23, 1, []))
