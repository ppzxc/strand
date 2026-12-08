import hashlib
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
WRAPPER = ROOT / "gradlew"


class DependencyLockingTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.project = self.root / "project"
        self.repository = self.project / "repo"
        self.project.mkdir()
        self.artifact = self.repository / "com/example/approved/1.0"
        self.artifact.mkdir(parents=True)
        (self.project / "settings.gradle").write_text("rootProject.name = 'dependency-lock-fixture'\n")
        (self.project / "build.gradle").write_text(
            "plugins { id 'java' }\n"
            "repositories { maven { url = uri('repo') } }\n"
            "dependencies { implementation 'com.example:approved:1.0' }\n"
            "dependencyLocking { lockAllConfigurations() }\n"
            "tasks.register('resolveCompileClasspath') { doLast { configurations.compileClasspath.resolve() } }\n"
        )
        self.pom = self.artifact / "approved-1.0.pom"
        self.pom.write_text(
            "<project><modelVersion>4.0.0</modelVersion>"
            "<groupId>com.example</groupId><artifactId>approved</artifactId>"
            "<version>1.0</version></project>\n"
        )
        self.jar = self.artifact / "approved-1.0.jar"
        with zipfile.ZipFile(self.jar, "w") as archive:
            archive.writestr("empty.txt", "approved artifact\n")
        (self.project / "gradle.lockfile").write_text(
            "com.example:approved:1.0=compileClasspath,runtimeClasspath\nempty=\n"
        )
        self.verification = self.project / "gradle/verification-metadata.xml"
        self.verification.parent.mkdir()
        self.write_verification()

    def write_verification(self, jar_checksum=None):
        component = ET.Element("component", group="com.example", name="approved", version="1.0")
        for artifact in (self.jar, self.pom):
            checksum = hashlib.sha256(artifact.read_bytes()).hexdigest()
            if artifact == self.jar and jar_checksum is not None:
                checksum = jar_checksum
            entry = ET.SubElement(component, "artifact", name=artifact.name)
            ET.SubElement(entry, "sha256", value=checksum, origin="approved fixture")
        components = ET.Element("components")
        components.append(component)
        configuration = ET.Element("configuration")
        ET.SubElement(configuration, "verify-metadata").text = "true"
        ET.SubElement(configuration, "verify-signatures").text = "false"
        metadata = ET.Element("verification-metadata")
        metadata.extend((configuration, components))
        ET.ElementTree(metadata).write(self.verification, encoding="utf-8", xml_declaration=True)

    def run_compile(self):
        return subprocess.run(
            [str(WRAPPER), "-p", str(self.project), "--offline", "--no-configuration-cache", "resolveCompileClasspath"],
            capture_output=True,
            text=True,
            timeout=120,
        )

    def test_approved_lock_and_checksums_allow_resolution(self):
        result = self.run_compile()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_changed_lock_resolution_fails(self):
        build_file = self.project / "build.gradle"
        build_file.write_text(
            build_file.read_text().replace("com.example:approved:1.0", "com.example:approved:1.1")
        )
        result = self.run_compile()
        self.assertNotEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("com.example:approved", result.stdout + result.stderr)

    def test_changed_artifact_checksum_fails(self):
        self.write_verification(jar_checksum="0" * 64)
        result = self.run_compile()
        self.assertNotEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("checksum", (result.stdout + result.stderr).lower())

    def test_repository_uses_checked_in_locks_and_verification_metadata(self):
        root_build = (ROOT / "build.gradle.kts").read_text()
        build_logic = (ROOT / "build-logic/build.gradle.kts").read_text()
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        publication = (ROOT / ".github/scripts/verify-publication.sh").read_text()
        osv_inputs = (ROOT / ".github/scripts/osv_inputs.py").read_text()
        consumer = (ROOT / "verification/publication/build.gradle.kts").read_text()
        self.assertIn("dependencyLocking", root_build)
        self.assertIn("dependencyLocking", build_logic)
        self.assertIn("dependencyLocking", consumer)
        self.assertIn("verification/publication/locks/$transport-$metadata/gradle.lockfile", publication)
        self.assertIn('cp "$consumer/gradle.lockfile" "$lock_dir/gradle.lockfile"', publication)
        self.assertIn('"build/publication-verification/consumers/netty-pom/gradle.lockfile"', osv_inputs)
        self.assertTrue((ROOT / "gradle/verification-metadata.xml").is_file())
        for project in (
            "build-logic",
            "strand-api",
            "strand-core",
            "strand-nio",
            "strand-netty",
            "strand-conformance",
            "strand-examples",
            "strand-integration-test",
            "strand-benchmark",
            "strand-load",
        ):
            self.assertTrue((ROOT / project / "gradle.lockfile").is_file())
        for transport in ("nio", "netty"):
            for metadata in ("module", "pom"):
                approved = ROOT / f"verification/publication/locks/{transport}-{metadata}/gradle.lockfile"
                resolved = ROOT / f"build/publication-verification/consumers/{transport}-{metadata}/gradle.lockfile"
                self.assertEqual(resolved.read_bytes(), approved.read_bytes())
        self.assertNotIn("--write-locks", workflow)
        self.assertNotIn("--write-verification-metadata", workflow)

    def test_verification_metadata_covers_all_locked_dependencies(self):
        metadata = ET.parse(ROOT / "gradle/verification-metadata.xml")
        namespace = {"g": "https://schema.gradle.org/dependency-verification"}
        verify_metadata = metadata.find("./g:configuration/g:verify-metadata", namespace)
        self.assertIsNotNone(verify_metadata)
        self.assertEqual(verify_metadata.text, "true")

        trusted = [
            (entry.attrib.get("group"), entry.attrib.get("name"), entry.attrib.get("regex"))
            for entry in metadata.findall("./g:configuration/g:trusted-artifacts/g:trust", namespace)
        ]
        self.assertEqual(
            set(trusted),
            {
                ("io.github.ppzxc", "strand-api", None),
                ("io.github.ppzxc", "strand-core", None),
                ("io.github.ppzxc", "strand-netty", None),
                ("io.github.ppzxc", "strand-nio", None),
            },
        )

        components = metadata.findall("./g:components/g:component", namespace)
        verified_coords = set()
        for component in components:
            coord = (component.attrib["group"], component.attrib["name"], component.attrib["version"])
            verified_coords.add(coord)
            artifacts = component.findall("g:artifact", namespace)
            self.assertGreater(len(artifacts), 0, coord)
            for artifact in artifacts:
                checksum = artifact.find("g:sha256", namespace)
                self.assertIsNotNone(checksum, (coord, artifact.attrib.get("name")))
                value = checksum.attrib.get("value", "")
                self.assertRegex(value, r"^[0-9a-f]{64}$", (coord, artifact.attrib.get("name")))

        lockfiles = [
            ROOT / "build-logic/gradle.lockfile",
            *(ROOT / name / "gradle.lockfile" for name in (
                "strand-api",
                "strand-core",
                "strand-nio",
                "strand-netty",
                "strand-conformance",
                "strand-examples",
                "strand-integration-test",
                "strand-benchmark",
                "strand-load",
            )),
            *(ROOT / f"verification/publication/locks/{transport}-{mode}/gradle.lockfile"
              for transport in ("nio", "netty")
              for mode in ("module", "pom")),
        ]
        locked_coords = set()
        for lockfile in lockfiles:
            for raw_line in lockfile.read_text(encoding="utf-8").splitlines():
                line = raw_line.strip()
                if not line or line.startswith("#") or line.startswith("empty=") or "=" not in line:
                    continue
                group, name, version = line.split("=", 1)[0].split(":", 2)
                if group == "io.github.ppzxc" and name.startswith("strand-"):
                    continue
                locked_coords.add((group, name, version))

        self.assertEqual(sorted(locked_coords - verified_coords), [])


if __name__ == "__main__":
    unittest.main()
