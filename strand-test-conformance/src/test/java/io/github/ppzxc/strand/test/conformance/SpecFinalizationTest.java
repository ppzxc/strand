package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class SpecFinalizationTest {

    static final Path ROOT = RequirementIndex.repositoryRoot();
    static final Path SPEC = RequirementIndex.specificationFile();
    static final Path FORMAT = ROOT.resolve("docs/specification/STRAND_CONFORMANCE_VECTORS.md");
    static final Path GLOSSARY = ROOT.resolve("GLOSSARY.md");

    static List<String> lines(final Path file) throws IOException {
        return Files.readAllLines(file, StandardCharsets.UTF_8);
    }

    static String read(final Path file) throws IOException {
        return String.join("\n", lines(file));
    }

    static Set<String> specTerms() throws IOException {
        final Set<String> terms = new LinkedHashSet<>();
        boolean inTermSection = false;
        for (final String line : lines(SPEC)) {
            if (line.startsWith("### ")) {
                inTermSection = line.startsWith("### 1.3 ");
            } else if (inTermSection && line.startsWith("| **")) {
                final Matcher termMatcher =
                        Pattern.compile("^\\| \\*\\*(.+?)\\*\\*").matcher(line);
                if (termMatcher.find()) {
                    terms.add(termMatcher.group(1));
                }
            }
        }
        return terms;
    }

    @Test
    void projectVersionMatchesSpecMajorMinor() throws IOException {
        final Matcher spec =
                Pattern.compile("\\*\\*규격 버전 \\(Version\\)\\*\\*: (\\S+)").matcher(read(SPEC));
        final Matcher project =
                Pattern.compile("(?m)^version=(\\S+)$").matcher(read(ROOT.resolve("gradle.properties")));
        final boolean hasSpecVersion = spec.find();
        final boolean hasProjectVersion = project.find();
        assertSoftly(softly -> {
            softly.assertThat(hasSpecVersion).as("규격의 규격 버전 줄").isTrue();
            softly.assertThat(hasProjectVersion)
                    .as("gradle.properties의 version")
                    .isTrue();
            Optional.of(project)
                    .filter(ignored -> hasProjectVersion && hasSpecVersion)
                    .ifPresent(version -> softly.assertThat(majorMinor(version.group(1)))
                            .as("프로젝트 version(%s)과 규격 버전(%s)의 major.minor", version.group(1), spec.group(1))
                            .isEqualTo(majorMinor(spec.group(1))));
        });
    }

    static String majorMinor(final String version) {
        final Matcher versionMatcher =
                Pattern.compile("^(\\d+\\.\\d+)(?:\\..*|-.*)?$").matcher(version);
        assertThat(versionMatcher.matches()).as("version 형식 " + version).isTrue();
        return versionMatcher.group(1);
    }

    static List<String> exampleBlocks() throws IOException {
        final List<String> blocks = new ArrayList<>();
        boolean section10 = false;
        boolean inBlock = false;
        final StringBuilder current = new StringBuilder();
        for (final String line : lines(FORMAT)) {
            if (line.startsWith("## ")) {
                section10 = line.startsWith("## 10. ");
            } else if (section10 && Objects.equals(line, "```json")) {
                inBlock = true;
                current.setLength(0);
            } else if (inBlock && Objects.equals(line, "```")) {
                inBlock = false;
                blocks.add(current.toString());
            } else if (inBlock) {
                current.append(line).append('\n');
            }
        }
        return blocks;
    }

    static int checkExampleFrames(final SoftAssertions softly, final JsonObject step) {
        final byte[] bytes = Bytes.fromHex(step.get("hex").getAsString());
        int offset = 0;
        if (bytes.length >= 8 && Objects.equals(Bytes.toHex(Arrays.copyOf(bytes, 6)), "c0de53545230")) {
            offset = 8;
        }
        int frames = 0;
        while (offset < bytes.length) {
            softly.assertThat(bytes.length - offset).as("헤더 20바이트 이상: %s", step).isGreaterThanOrEqualTo(20);
            final long length = Bytes.readUnsignedInt(bytes, offset);
            softly.assertThat(length).as("length는 16 이상: %s", step).isGreaterThanOrEqualTo(16);
            softly.assertThat(offset + 4L + length)
                    .as("프레임 경계가 hex 끝과 맞는다: %s", step)
                    .isLessThanOrEqualTo(bytes.length);
            offset = (int) (offset + 4L + length);
            frames++;
        }
        softly.assertThat(offset).as("남는 바이트가 없다: %s", step).isEqualTo(bytes.length);
        return frames;
    }

    static int checkResultCertainty(final SoftAssertions softly, final JsonObject step) {
        int results = 0;
        for (final JsonElement event : array(step, "events")) {
            if (Objects.equals(event.getAsJsonObject().get("event").getAsString(), "result")) {
                results++;
                softly.assertThat(event.getAsJsonObject().has("certainty"))
                        .as("%s", event)
                        .isTrue();
            }
        }
        return results;
    }

    static int checkCloseStreamId(final SoftAssertions softly, final JsonObject step) {
        int closes = 0;
        for (final JsonElement frame : array(step, "send")) {
            if (Objects.equals(frame.getAsJsonObject().get("type").getAsString(), "CLOSE")) {
                closes++;
                softly.assertThat(frame.getAsJsonObject().has("last_stream_id"))
                        .as("%s", frame)
                        .isTrue();
            }
        }
        return closes;
    }

    static JsonArray array(final JsonObject object, final String key) {
        return object.has(key) ? object.getAsJsonArray(key) : new JsonArray();
    }
}
