package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class SpecFinalizationTest {

    private static final Path ROOT = RequirementIndex.repositoryRoot();
    private static final Path SPEC = RequirementIndex.specificationFile();
    private static final Path FORMAT = ROOT.resolve("docs/specification/STRAND_CONFORMANCE_VECTORS.md");
    private static final Path GLOSSARY = ROOT.resolve("GLOSSARY.md");

    private static List<String> lines(final Path file) throws IOException {
        return Files.readAllLines(file, StandardCharsets.UTF_8);
    }

    private static String read(final Path file) throws IOException {
        return String.join("\n", lines(file));
    }

    private static Set<String> specTerms() throws IOException {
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
            if (hasSpecVersion && hasProjectVersion) {
                softly.assertThat(majorMinor(project.group(1)))
                        .as("프로젝트 version(%s)과 규격 버전(%s)의 major.minor", project.group(1), spec.group(1))
                        .isEqualTo(majorMinor(spec.group(1)));
            }
        });
    }

    @Test
    void implementationOnlyPatchReleaseKeepsSpecMajorMinor() {
        assertSoftly(softly -> {
            softly.assertThat(majorMinor("0.2.1")).isEqualTo(majorMinor("0.2.0"));
            softly.assertThat(majorMinor("0.3.0")).isNotEqualTo(majorMinor("0.2.0"));
            softly.assertThat(majorMinor("0.2.0-SNAPSHOT")).isEqualTo("0.2");
        });
    }

    private static String majorMinor(final String version) {
        final Matcher versionMatcher =
                Pattern.compile("^(\\d+\\.\\d+)(?:\\..*|-.*)?$").matcher(version);
        assertThat(versionMatcher.matches()).as("version 형식 " + version).isTrue();
        return versionMatcher.group(1);
    }

    @Test
    void glossaryHasNoPendingSpecMarkers() throws IOException {
        assertThat(read(GLOSSARY)).doesNotContain("규격에 추가 예정").doesNotContain("개정 예정");
    }

    @Test
    void everyGlossaryTermLinkedToSection13IsDefinedThere() throws IOException {
        final List<String> glossary = lines(GLOSSARY);
        final Set<String> terms = specTerms();
        final List<String> missing = new ArrayList<>();
        for (int i = 0; i + 1 < glossary.size(); i++) {
            final Matcher name = Pattern.compile("^\\*\\*(.+?)\\*\\*:$").matcher(glossary.get(i));
            if (name.find()
                    && glossary.get(i + 1).contains("STRAND_SPECIFICATION.md#13-용어")
                    && !terms.contains(name.group(1))) {
                missing.add(name.group(1));
            }
        }
        assertThat(missing).as("용어집이 1.3절 정의로 링크하지만 1.3절 표에 없는 용어").isEmpty();
    }

    @Test
    void headOfLineBlockingIsDefinedInSection13() throws IOException {
        assertThat(specTerms()).contains("줄 앞 막힘 (Head-of-Line Blocking)");
    }

    @Test
    void glossaryIntroFollowsPositioning() throws IOException {
        final String intro = lines(GLOSSARY).stream()
                .filter(l -> l.startsWith("strand는 "))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertThat(intro).doesNotContain("고성능").contains("단일 연결");
    }

    @Test
    void timeoutHintIsDistinguishedFromRequestDeadline() throws IOException {
        final String row = lines(SPEC).stream()
                .filter(l -> l.startsWith("| `0x0001` | `timeout`"))
                .findFirst()
                .orElseThrow(AssertionError::new);
        assertThat(row).as("2.4.2절 timeout은 요청 기한(4.4.1절)과 다른 힌트임을 밝힌다").contains("4.4.1절");
    }

    @Test
    void specificationsLeaveNoVersion010Traces() throws IOException {
        final List<Path> files = Arrays.asList(SPEC, FORMAT);
        final List<String> contents = Arrays.asList(read(SPEC), read(FORMAT));
        assertSoftly(softly -> {
            for (int i = 0; i < files.size(); i++) {
                softly.assertThat(contents.get(i))
                        .as(Objects.requireNonNull(files.get(i).getFileName()).toString())
                        .doesNotContain("세션", "16바이트", "OVERLOAD", "vector-format-1");
            }
        });
    }

    private static List<String> exampleBlocks() throws IOException {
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

    @Test
    void examplesAreFormat2VectorsThatLoad() throws IOException {
        final List<String> blocks = exampleBlocks();
        assertSoftly(softly -> {
            softly.assertThat(blocks).as("10.1~10.4 예시").hasSizeGreaterThanOrEqualTo(4);
            for (final String block : blocks) {
                final JsonObject file = JsonParser.parseString(block).getAsJsonObject();
                softly.assertThat(file.get("format").getAsInt()).isEqualTo(2);
                softly.assertThat(VectorLoader.parse("example.json", block)).isNotEmpty();
            }
        });
    }

    @Test
    void exampleHexFramesHave20ByteHeadersAndConsistentLength() throws IOException {
        final List<String> blocks = exampleBlocks();
        assertSoftly(softly -> {
            int frames = 0;
            for (final String block : blocks) {
                for (final JsonElement vector :
                        JsonParser.parseString(block).getAsJsonObject().getAsJsonArray("vectors")) {
                    for (final JsonElement step : vector.getAsJsonObject().getAsJsonArray("steps")) {
                        final JsonObject stepObject = step.getAsJsonObject();
                        if (!stepObject.has("hex")) {
                            continue;
                        }
                        final byte[] bytes = Bytes.fromHex(stepObject.get("hex").getAsString());
                        int offset = 0;
                        if (bytes.length >= 8 && Objects.equals(Bytes.toHex(Arrays.copyOf(bytes, 6)), "c0de53545230")) {
                            offset = 8;
                        }
                        while (offset < bytes.length) {
                            softly.assertThat(bytes.length - offset)
                                    .as("헤더 20바이트 이상: %s", stepObject)
                                    .isGreaterThanOrEqualTo(20);
                            final long length = Bytes.readUnsignedInt(bytes, offset);
                            softly.assertThat(length)
                                    .as("length는 16 이상: %s", stepObject)
                                    .isGreaterThanOrEqualTo(16);
                            softly.assertThat(offset + 4L + length)
                                    .as("프레임 경계가 hex 끝과 맞는다: %s", stepObject)
                                    .isLessThanOrEqualTo(bytes.length);
                            offset = (int) (offset + 4L + length);
                            frames++;
                        }
                        softly.assertThat(offset)
                                .as("남는 바이트가 없다: %s", stepObject)
                                .isEqualTo(bytes.length);
                    }
                }
            }
            softly.assertThat(frames).isGreaterThanOrEqualTo(8);
        });
    }

    @Test
    void exampleResultsCarryCertaintyAndCloseCarriesLastStreamId() throws IOException {
        final List<String> blocks = exampleBlocks();
        assertSoftly(softly -> {
            int results = 0;
            int closes = 0;
            for (final String block : blocks) {
                for (final JsonElement vector :
                        JsonParser.parseString(block).getAsJsonObject().getAsJsonArray("vectors")) {
                    for (final JsonElement step : vector.getAsJsonObject().getAsJsonArray("steps")) {
                        final JsonObject stepObject = step.getAsJsonObject();
                        for (final JsonElement ev : array(stepObject, "events")) {
                            if (Objects.equals(ev.getAsJsonObject().get("event").getAsString(), "result")) {
                                results++;
                                softly.assertThat(ev.getAsJsonObject().has("certainty"))
                                        .as("%s", ev)
                                        .isTrue();
                            }
                        }
                        for (final JsonElement frame : array(stepObject, "send")) {
                            if (Objects.equals(
                                    frame.getAsJsonObject().get("type").getAsString(), "CLOSE")) {
                                closes++;
                                softly.assertThat(frame.getAsJsonObject().has("last_stream_id"))
                                        .as("%s", frame)
                                        .isTrue();
                            }
                        }
                    }
                }
            }
            softly.assertThat(results).isGreaterThanOrEqualTo(1);
            softly.assertThat(closes).isGreaterThanOrEqualTo(1);
        });
    }

    private static JsonArray array(final JsonObject object, final String key) {
        return object.has(key) ? object.getAsJsonArray(key) : new JsonArray();
    }
}
