import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from check_warning_baseline import matches_baseline, parse_warnings


class WarningBaselineTest(unittest.TestCase):
    def test_parses_gradle_and_maven_modulepath_diagnostics(self):
        root = Path("/repo")
        gradle = (
            "/repo/deploy-test/shared/module/module-info.java:2: warning: "
            "[requires-automatic] requires directive for an automatic module"
        )
        maven = (
            "[WARNING] /repo/deploy-test/shared/module/module-info.java:[2,35] "
            "[requires-automatic] requires directive for an automatic module"
        )
        expected = {
            "compileJava|main|11|deploy-test/shared/module/module-info.java:2|"
            "requires-automatic|requires directive for an automatic module"
        }

        self.assertEqual(parse_warnings(gradle, root), expected)
        self.assertEqual(parse_warnings(maven, root), expected)

    def test_error_prone_warnings_must_match_the_exact_baseline(self):
        script = Path(__file__).resolve().with_name("check_warning_baseline.py")
        source = script.parents[2] / "deploy-test/shared/src/main/java/strand/deploytest/Main.java"
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / "output.log"
            for consumer, warning in (
                ("gradle-classpath", f"{source}:9: warning:"),
                ("maven-classpath", f"[WARNING] {source}:[9,3]"),
            ):
                with self.subTest(consumer=consumer):
                    log.write_text(f"{warning} [MissingBraces] new assessment warning\n")
                    command = [sys.executable, str(script), consumer, str(log)]
                    result = subprocess.run(command, capture_output=True, text=True)
                    self.assertEqual(result.returncode, 1)
                    self.assertIn("|MissingBraces|", result.stderr)

                    with log.open("a") as output:
                        output.write(f"{warning} [DefaultCharset] existing warning\n")
                    result = subprocess.run(command, capture_output=True, text=True)
                    self.assertEqual(result.returncode, 1, result.stderr)
                    self.assertIn("|DefaultCharset|", result.stderr)
                    self.assertIn("|MissingBraces|", result.stderr)

    def test_truncated_warning_output_fails_harness(self):
        script = Path(__file__).resolve().with_name("check_warning_baseline.py")
        with tempfile.TemporaryDirectory() as directory:
            log = Path(directory) / "output.log"
            log.write_text("only showing the first 100 warnings, of 101 total; use -Xmaxwarns to see more\n")
            result = subprocess.run(
                [sys.executable, str(script), "gradle-classpath", str(log)],
                capture_output=True, text=True,
            )
            self.assertEqual(result.returncode, 1, result.stderr)
            self.assertIn("truncated", result.stderr)

    def test_only_new_error_prone_warnings_can_omit_a_location(self):
        output = (
            "warning: [MethodCanBeStatic] new diagnosis without source position\n"
            "[WARNING] [MethodCanBeStatic] new diagnosis from Maven without source position\n"
            "warning: [DefaultCharset] existing diagnosis without source position\n"
        )
        self.assertEqual(
            parse_warnings(output, Path("/repo"), frozenset({"MethodCanBeStatic"})),
            {"UNPARSED|warning: [DefaultCharset] existing diagnosis without source position"},
        )

    def test_warning_path_can_contain_spaces(self):
        output = "/repo copy/foo.java:9: warning: [rawtypes] found raw type"
        self.assertEqual(
            parse_warnings(output, Path("/repo copy")),
            {"compileJava|main|11|foo.java:9|rawtypes|found raw type"},
        )

    def test_error_prone_source_excerpt_is_not_a_diagnostic(self):
        self.assertEqual(
            parse_warnings('    System.out.println("warning: message");', Path("/repo")),
            set(),
        )

    def test_added_warning_does_not_match_baseline(self):
        self.assertFalse(matches_baseline({"known", "new"}, {"known"}))

    def test_warning_at_another_location_is_not_ignored(self):
        output = "/repo/deploy-test/shared/src/Unexpected.java:9: warning: [NewRule] new finding"
        self.assertEqual(
            parse_warnings(output, Path("/repo")),
            {"compileJava|main|11|deploy-test/shared/src/Unexpected.java:9|NewRule|new finding"},
        )

    def test_missing_warning_does_not_match_baseline(self):
        self.assertFalse(matches_baseline(set(), {"known"}))

    def test_clean_consumer_matches_empty_baseline(self):
        self.assertTrue(matches_baseline(set(), set()))


if __name__ == "__main__":
    unittest.main()
