import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
TEMPLATE = ROOT / "verification/publication"
REPOSITORY = ROOT / "build/publication-verification/repository"


def property_value(name):
    for line in (ROOT / "gradle.properties").read_text().splitlines():
        if line.startswith(f"{name}="):
            return line.split("=", 1)[1]
    raise ValueError(f"Missing {name} in gradle.properties")


class PublicationVerificationTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.consumer = self.root / "consumer"
        shutil.copytree(TEMPLATE, self.consumer)
        self.version = property_value("version")
        self.netty_version = property_value("nettyVersion")

    def run_consumer(self, repository, mode, *extra):
        return subprocess.run(
            [
                str(ROOT / "gradlew"), "-p", str(self.consumer), "--no-configuration-cache",
                "--refresh-dependencies", f"-PstrandVersion={self.version}",
                f"-PnettyVersion={self.netty_version}", f"-PpublicationMetadata={mode}",
                f"-PpublicationRepository={repository}", "run", *extra,
            ],
            capture_output=True,
            text=True,
            timeout=180,
        )

    def test_missing_metadata_fails_for_each_supported_metadata_kind(self):
        for mode, extension in (("module", "module"), ("pom", "pom")):
            with self.subTest(mode=mode):
                repository = self.root / f"repository-{mode}"
                shutil.copytree(REPOSITORY, repository)
                artifact = repository / "io/github/ppzxc/strand-core" / self.version
                (artifact / f"strand-core-{self.version}.{extension}").unlink()
                result = self.run_consumer(repository, mode)
                self.assertNotEqual(result.returncode, 0, result.stdout)
                self.assertIn(f"Could not find io.github.ppzxc:strand-core:{self.version}", result.stdout + result.stderr)

    def test_wrong_expected_version_fails_at_runtime(self):
        result = self.run_consumer(REPOSITORY, "module", "--args=wrong-version")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("Incorrect core version", result.stdout + result.stderr)

    def test_unexpected_runtime_dependency_fails(self):
        script = self.consumer / "build.gradle.kts"
        with script.open("a") as output:
            output.write(f'\ndependencies {{ implementation("io.netty:netty-codec-http:{self.netty_version}") }}\n')
        result = self.run_consumer(REPOSITORY, "module")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("Unexpected resolved modules", result.stdout + result.stderr)
        self.assertIn("io.netty:netty-codec-http", result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
