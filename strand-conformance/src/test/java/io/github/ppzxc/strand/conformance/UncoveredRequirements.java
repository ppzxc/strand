package io.github.ppzxc.strand.conformance;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class UncoveredRequirements {

    private static final int MIN_PARTS = 3;

    static final String UNOBSERVABLE = "관측불가";
    static final String UNSUPPORTED = "형식미지원";
    static final List<String> CATEGORIES = Collections.unmodifiableList(Arrays.asList(UNOBSERVABLE, UNSUPPORTED));

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Requirement entries are parsed in order and then read from one immutable test fixture.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<String, String[]> entries = new LinkedHashMap<>();

    private final List<String> problemLines = new ArrayList<>();

    private UncoveredRequirements() {}

    static UncoveredRequirements parse(final List<String> lines) {
        final UncoveredRequirements result = new UncoveredRequirements();
        for (final String line : significant(lines)) {
            final String[] parts = line.split("\\s+", 3);
            if (parts.length < MIN_PARTS) {
                result.problemLines.add("`req-… 범주 사유` 형식이 아니다: " + line);
                continue;
            }
            if (!Check.REQUIREMENT_ID.matcher(parts[0]).matches()) {
                result.problemLines.add("첫 칸이 요구사항 식별자가 아니다: " + line);
                continue;
            }
            if (!CATEGORIES.contains(parts[1])) {
                result.problemLines.add(parts[0] + "의 범주 표지가 " + CATEGORIES + " 중 하나가 아니다: " + parts[1]);
                continue;
            }
            if (result.entries.containsKey(parts[0])) {
                result.problemLines.add("식별자가 두 번 올랐다: " + parts[0]);
                continue;
            }
            result.entries.put(parts[0], categoryAndReason(parts));
        }
        return result;
    }

    private static String[] categoryAndReason(final String... parts) {
        return new String[] {parts[1], parts[2]};
    }

    static UncoveredRequirements load() throws IOException {
        return parse(resourceLines("/uncovered-requirements.txt"));
    }

    static List<String> dataLines(final String name) throws IOException {
        return significant(resourceLines(name));
    }

    private static List<String> significant(final List<String> lines) {
        return lines.stream()
                .map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .collect(Collectors.toList());
    }

    static List<String> resourceLines(final String name) throws IOException {
        try (InputStream stream = UncoveredRequirements.class.getResourceAsStream(name)) {
            if (stream == null) {
                throw new IllegalStateException(name + " 리소스가 없다");
            }
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
                    BufferedReader lines = new BufferedReader(reader)) {
                return lines.lines().collect(Collectors.toList());
            }
        }
    }

    List<String> problems() {
        return Collections.unmodifiableList(problemLines);
    }

    Set<String> ids() {
        return Collections.unmodifiableSet(entries.keySet());
    }

    String category(final String requirementId) {
        return entries.get(requirementId)[0];
    }

    String reason(final String requirementId) {
        return entries.get(requirementId)[1];
    }
}
