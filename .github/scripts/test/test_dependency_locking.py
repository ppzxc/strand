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

    def test_ci_compile_artifacts_have_approved_checksums(self):
        metadata = ET.parse(ROOT / "gradle/verification-metadata.xml")
        namespace = {"g": "https://schema.gradle.org/dependency-verification"}
        components = metadata.findall(
            "./g:components/g:component",
            namespace,
        )
        expected = {
            ("com.fasterxml", "oss-parent", "69", "oss-parent-69.pom"):
                "3856d584aaa1c8e33ce94c67244f71f6f70538a259ffe8e781761b9faaad875f",
            ("com.fasterxml.jackson", "jackson-base", "2.22.1", "jackson-base-2.22.1.pom"):
                "3f5f597c7474d90fe27060477f243b804bec705dc60feca4de27ca326386448a",
            ("com.fasterxml.jackson", "jackson-base", "2.22.3", "jackson-base-2.22.3.pom"):
                "1991ff35885b389eb29c23ae318c8eca66562915205bdeea53c722a5bd1b3bcb",
            ("com.fasterxml.jackson", "jackson-base", "2.22.4", "jackson-base-2.22.4.pom"):
                "51b5cc57df78f50a43210e577075f68399e31dde7150455e179d249e637582a1",
            ("com.fasterxml.jackson", "jackson-bom", "2.19.2", "jackson-bom-2.19.2.pom"):
                "22006be70fd018099e99c6c27ac0982320f3a0f3c2ce053c55703579a5eea303",
            ("com.fasterxml.jackson", "jackson-bom", "2.22.1", "jackson-bom-2.22.1.pom"):
                "b366aa5fd26958e2308a4807e5d42b14706b001b3ccbf138e31b8698dc0ac0ec",
            ("com.fasterxml.jackson", "jackson-parent", "2.19.3", "jackson-parent-2.19.3.pom"):
                "23d186c8d8cd06015d022c710c715423d660d49e2973b15870b029cc26018682",
            ("com.fasterxml.jackson.dataformat", "jackson-dataformats-text", "2.22.1", "jackson-dataformats-text-2.22.1.pom"):
                "8168041b51313716c4fdaaa046376b0efee78b1c42ce73a2a5d1c4af8a1ba0b6",
            ("com.fasterxml.jackson.dataformat", "jackson-dataformats-text", "2.22.3", "jackson-dataformats-text-2.22.3.pom"):
                "8cf73665c9bd9ff974349bf1579ec0a7fab1c0e96ef9e71e3399984e704e112f",
            ("com.fasterxml.jackson.datatype", "jackson-datatypes-collections", "2.22.4", "jackson-datatypes-collections-2.22.4.pom"):
                "1ec2fb31c1f0c3e42a8dcfcca810c1df095700c542dea23d3ad6cae26e5795df",
            ("com.fasterxml.jackson.module", "jackson-modules-java8", "2.22.4", "jackson-modules-java8-2.22.4.pom"):
                "20cdf333d224a91e6a4b548f8f4515790e34efc19cadc41f06173f51d97ac70d",
            ("com.google.guava", "guava-parent", "33.7.2-jre", "guava-parent-33.7.2-jre.pom"):
                "a81570d53c8710355e0216a4405afa93834b17c4cdd0ed9aa8beede3a132bbbe",
            ("com.google.guava", "guava-parent", "33.8.0-jre", "guava-parent-33.8.0-jre.pom"):
                "31b614120ff2858dd84fded11a96b8c00cb75abc8bfcdd14b6551050e27bcdc1",
            ("jakarta.platform", "jakarta.jakartaee-bom", "9.1.0", "jakarta.jakartaee-bom-9.1.0.pom"):
                "df98e0266219fdbb82562826d79a3a20776a8ba02aa787f0f0765a538654c8a4",
            ("jakarta.platform", "jakartaee-api-parent", "9.1.0", "jakartaee-api-parent-9.1.0.pom"):
                "a7702c487026802784b5797b62330a8b8d6592bf0f4737b25c67a5eac82659c0",
            ("org.apache.groovy", "groovy-bom", "4.0.27", "groovy-bom-4.0.27.module"):
                "d6c2254c8347b84cda84caf74914a187c2f377e4284e8d8bb3f901521810aa8b",
            ("org.apache.groovy", "groovy-bom", "4.0.27", "groovy-bom-4.0.27.pom"):
                "aa44eb52bfdfe61d27b3e450d2b348d88deaa3437ab4d9d49a84095348f9f6fb",
            ("org.apache.logging.log4j", "log4j", "2.26.1", "log4j-2.26.1.pom"):
                "ea4705725fd94bf5debe2911d4ea7af20898603f68354e64b2461a0f249e445d",
            ("org.apache.logging.log4j", "log4j-bom", "2.26.1", "log4j-bom-2.26.1.pom"):
                "4415ad189dd04db54958a43e23b37cc397a1edee9e888214b8bd47fbe819072e",
            ("org.jetbrains.kotlinx", "kotlinx-coroutines-bom", "1.8.0", "kotlinx-coroutines-bom-1.8.0.pom"):
                "1239e9dbe1397cd5971342956b2511bc3ace7b641842e4372a088dcfa8b9ad55",
            ("org.junit", "junit-bom", "5.10.1", "junit-bom-5.10.1.module"):
                "21b0afcfffe2ecb3770f5eb00ae7a19feaee94e771fa3918173850dae78067b7",
            ("org.junit", "junit-bom", "5.13.4", "junit-bom-5.13.4.module"):
                "e959288fde1b1b050d9bc082fc786789128da5d2853091468fca504104bdf400",
            ("org.junit", "junit-bom", "5.13.4", "junit-bom-5.13.4.pom"):
                "d7a08a99b2502f0bb68cd4e1f984f0bf69324aaa208bd0f73366c03fc3548a42",
            ("org.junit", "junit-bom", "5.14.1", "junit-bom-5.14.1.module"):
                "278acb11ccc9998694224386f96fb4941a22edb42cb446c92e0f1f33014b6b48",
            ("org.junit", "junit-bom", "5.14.2", "junit-bom-5.14.2.module"):
                "5d26f4440392326dd2483cf490143eea1495d5095459a0b9651a7b1b38e24ebf",
            ("org.junit", "junit-bom", "5.14.3", "junit-bom-5.14.3.module"):
                "f25c40bfa52c8b7b425d576a88f310f6432616d62ba5893203fa27dfbc9f025e",
            ("org.junit", "junit-bom", "6.1.3", "junit-bom-6.1.3.module"):
                "9f5d57dadcfa07f7b38efcfb22b052ece188922a1df76b5a98e44a1df7a7701b",
            ("org.ow2", "ow2", "1.5", "ow2-1.5.pom"):
                "0f8a1b116e760b8fe6389c51b84e4b07a70fc11082d4f936e453b583dd50b43b",
            ("org.springframework", "spring-framework-bom", "5.3.39", "spring-framework-bom-5.3.39.module"):
                "f88b40e2a50333b40b42f181eee272b75ec75dd8666cb145bd90b15b97e183e3",
            ("org.springframework", "spring-framework-bom", "5.3.39", "spring-framework-bom-5.3.39.pom"):
                "f6d481093e75767cba1ac7e1db38f8f692cbe3e38744693371a75aeb21c6148b",
        }
        for (group, name, version, artifact_name), expected_checksum in expected.items():
            with self.subTest(group=group, name=name, version=version, artifact=artifact_name):
                matches = [
                    component
                    for component in components
                    if component.attrib == {"group": group, "name": name, "version": version}
                ]
                self.assertEqual(len(matches), 1)
                artifacts = [
                    artifact
                    for artifact in matches[0].findall("g:artifact", namespace)
                    if artifact.attrib.get("name") == artifact_name
                ]
                self.assertEqual(len(artifacts), 1)
                checksum = artifacts[0].find("g:sha256", namespace)
                self.assertIsNotNone(checksum)
                self.assertEqual(checksum.attrib.get("value"), expected_checksum)


if __name__ == "__main__":
    unittest.main()
