import json
import shutil
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
TEMPLATE = ROOT / "verification/publication"
REPOSITORY = ROOT / "build/publication-verification/repository"
TRANSPORTS = ("nio", "netty")
METADATA_KINDS = ("module", "pom")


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
        self.consumers = {}
        self.version = property_value("version")
        self.netty_version = property_value("nettyVersion")

    def run_consumer(self, repository, transport, mode, task="run", *extra, write_locks=False):
        key = (transport, mode)
        consumer = self.consumers.get(key)
        if consumer is None:
            consumer = self.root / f"consumer-{transport}-{mode}"
            shutil.copytree(TEMPLATE, consumer)
            lockfile = ROOT / f"verification/publication/locks/{transport}-{mode}/gradle.lockfile"
            shutil.copyfile(lockfile, consumer / "gradle.lockfile")
            verification = consumer / "gradle/verification-metadata.xml"
            verification.parent.mkdir()
            shutil.copyfile(ROOT / "gradle/verification-metadata.xml", verification)
            self.consumers[key] = consumer
        command = [str(ROOT / "gradlew"), "-p", str(consumer), "--no-configuration-cache"]
        if write_locks:
            command.append("--write-locks")
        command.extend([
            "--refresh-dependencies", f"-PstrandVersion={self.version}",
            f"-PnettyVersion={self.netty_version}", f"-PpublicationMetadata={mode}",
            f"-PpublicationTransport={transport}",
            f"-PpublicationRepository={repository}", task, *extra,
        ])
        return subprocess.run(
            command,
            capture_output=True,
            text=True,
            timeout=180,
        )

    def test_missing_metadata_fails_for_each_supported_metadata_kind(self):
        for transport in TRANSPORTS:
            for mode in METADATA_KINDS:
                with self.subTest(transport=transport, mode=mode):
                    repository = self.root / f"repository-{transport}-{mode}"
                    shutil.copytree(REPOSITORY, repository)
                    artifact = repository / "io/github/ppzxc/strand-core" / self.version
                    (artifact / f"strand-core-{self.version}.{mode}").unlink()
                    for task in ("run", "runModular"):
                        with self.subTest(task=task):
                            result = self.run_consumer(repository, transport, mode, task)
                            self.assertNotEqual(result.returncode, 0, result.stdout)
                            self.assertIn(
                                f"Could not find io.github.ppzxc:strand-core:{self.version}",
                                result.stdout + result.stderr,
                            )

    def remove_strand_api_dependency(self, repository, transport, metadata):
        artifact = repository / f"io/github/ppzxc/strand-{transport}" / self.version
        metadata_file = artifact / f"strand-{transport}-{self.version}.{metadata}"
        if metadata == "pom":
            ET.register_namespace("", "http://maven.apache.org/POM/4.0.0")
            ET.register_namespace("xsi", "http://www.w3.org/2001/XMLSchema-instance")
            tree = ET.parse(metadata_file)
            dependencies = tree.find(".//{*}dependencies")
            removed = False
            for dependency in list(dependencies or []):
                group = dependency.findtext("{*}groupId")
                module = dependency.findtext("{*}artifactId")
                if group == "io.github.ppzxc" and module == "strand-api":
                    dependencies.remove(dependency)
                    removed = True
            tree.write(metadata_file, encoding="utf-8", xml_declaration=True)
        else:
            data = json.loads(metadata_file.read_text())
            removed = False
            for variant in data["variants"]:
                dependencies = variant.get("dependencies", [])
                retained = [
                    dependency for dependency in dependencies
                    if (dependency.get("group"), dependency.get("module")) != ("io.github.ppzxc", "strand-api")
                ]
                removed |= len(retained) != len(dependencies)
                variant["dependencies"] = retained
            metadata_file.write_text(json.dumps(data))
        self.assertTrue(removed, f"{transport} {metadata} metadata has no direct strand-api dependency")

    def test_missing_strand_api_dependency_fails_only_its_transport_consumer(self):
        for transport in TRANSPORTS:
            other_transport = "netty" if transport == "nio" else "nio"
            for mode in METADATA_KINDS:
                with self.subTest(transport=transport, mode=mode):
                    repository = self.root / f"repository-missing-api-{transport}-{mode}"
                    shutil.copytree(REPOSITORY, repository)
                    self.remove_strand_api_dependency(repository, transport, mode)

                    for task in ("run", "runModular"):
                        with self.subTest(task=task):
                            broken = self.run_consumer(repository, transport, mode, task)
                            self.assertNotEqual(broken.returncode, 0, broken.stdout)
                            failure = broken.stdout + broken.stderr
                            self.assertTrue(
                                "io.github.ppzxc.strand.api" in failure
                                or "Did not resolve 'io.github.ppzxc:strand-api" in failure,
                                failure,
                            )

                            independent = self.run_consumer(repository, other_transport, mode, task)
                            self.assertEqual(independent.returncode, 0, independent.stdout + independent.stderr)

    def test_wrong_expected_version_fails_at_runtime(self):
        result = self.run_consumer(REPOSITORY, "netty", "module", "run", "--args=wrong-version")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("Incorrect core version", result.stdout + result.stderr)

    def test_unexpected_runtime_dependency_fails(self):
        consumer = self.root / "consumer-netty-module"
        shutil.copytree(TEMPLATE, consumer)
        lockfile = ROOT / "verification/publication/locks/netty-module/gradle.lockfile"
        shutil.copyfile(lockfile, consumer / "gradle.lockfile")
        verification = consumer / "gradle/verification-metadata.xml"
        verification.parent.mkdir()
        shutil.copyfile(ROOT / "gradle/verification-metadata.xml", verification)
        self.consumers[("netty", "module")] = consumer
        script = consumer / "build.gradle.kts"
        with script.open("a") as output:
            output.write(f'\ndependencies {{ implementation("io.netty:netty-codec-http:{self.netty_version}") }}\n')
        result = self.run_consumer(REPOSITORY, "netty", "module", write_locks=True)
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("Unexpected resolved modules", result.stdout + result.stderr)
        self.assertIn("io.netty:netty-codec-http", result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
