import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "collect-error-prone-logs.py"


class ErrorProneLogsTest(unittest.TestCase):
    def test_collects_compile_tasks_and_fails_when_missing_or_truncated(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            subprocess.run(["git", "init", "-q", directory], check=True)
            for source in ("strand-sample/src/main/java/Main.java", "strand-sample/src/jmh/java/Bench.java"):
                file = root / source
                file.parent.mkdir(parents=True)
                file.touch()
            subprocess.run(["git", "add", "."], cwd=root, check=True)

            log = root / "check.log"
            output = root / "report"
            command = [sys.executable, str(SCRIPT), str(log), str(output)]
            diagnostic = f"{root}/strand-sample/src/main/java/Main.java:4: warning: [MissingBraces] add braces"
            main = f"> Task :strand-sample:compileJava\n{diagnostic}\n"
            jmh = "> Task :strand-sample:compileJmhJava\n"
            log.write_text(main + jmh)

            result = subprocess.run(command, cwd=root, capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn(diagnostic, (output / "strand-sample/main.log").read_text())
            self.assertIn("> Task :strand-sample:compileJmhJava", (output / "strand-sample/jmh.log").read_text())

            log.write_text(main + "> Task :strand-sample:compileJmhJava FROM-CACHE\n")
            result = subprocess.run(command, cwd=root, capture_output=True, text=True)
            self.assertEqual(result.returncode, 1, result.stderr)
            self.assertIn(":strand-sample:compileJmhJava FROM-CACHE", result.stderr)

            log.write_text(main + "only showing the first 100 warnings, of 101 total\n" + jmh)
            result = subprocess.run(command, cwd=root, capture_output=True, text=True)
            self.assertEqual(result.returncode, 1, result.stderr)
            self.assertIn(":strand-sample:compileJava", result.stderr)
            self.assertIn("truncated", result.stderr)


if __name__ == "__main__":
    unittest.main()
