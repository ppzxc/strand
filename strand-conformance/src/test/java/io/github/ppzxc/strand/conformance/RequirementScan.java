package io.github.ppzxc.strand.conformance;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "The specification scanner chains trimmed markdown lines while walking one document.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class RequirementScan {

    private static final Pattern HEADING = Pattern.compile("^#{2,4} (\\d+(?:\\.\\d+)*)\\.?(?:\\s|$)");

    private static final Pattern TOP_HEADING = Pattern.compile("^#{1,2}\\s");
    private static final Pattern HEADING_ANY = Pattern.compile("^#{1,6}\\s");
    private static final Pattern LIST_MARKER = Pattern.compile("^(?:[-*]|\\d+\\.)\\s.*");
    private static final Pattern TABLE_SEPARATOR = Pattern.compile("^\\|[\\s:|-]+\\|?$");

    private static final String KEYWORD_DEF = "- MUST, MUST NOT";

    private RequirementScan() {}

    static void scan(final RequirementIndex parsed, final String... lines) {
        int lineIndex = 0;
        while (lineIndex < lines.length) {
            final String line = lines[lineIndex];
            final Matcher heading = HEADING.matcher(line);
            if (heading.find()) {
                parsed.section = Optional.of(heading.group(1));
                lineIndex++;
            } else if (TOP_HEADING.matcher(line).find()) {

                parsed.section = Optional.empty();
                lineIndex++;
            } else if (line.startsWith("```")) {
                lineIndex = skipFence(lines, lineIndex);
            } else if (HEADING_ANY.matcher(line).find() || line.startsWith(KEYWORD_DEF)) {
                lineIndex++;
            } else {
                lineIndex = scanBlock(parsed, lines, lineIndex);
            }
        }
    }

    private static int skipFence(final String[] lines, final int open) {
        int lineIndex = open + 1;
        while (lineIndex < lines.length && !lines[lineIndex].startsWith("```")) {
            lineIndex++;
        }
        return Math.min(lineIndex + 1, lines.length);
    }

    private static int scanBlock(final RequirementIndex parsed, final String[] lines, final int index) {
        final RequirementIndex.Keyword lead = RequirementRecords.scanPlain(parsed, lines[index], index);
        final int next;
        if (lead == null) {
            next = index + 1;
        } else {
            next = scanEnumeration(parsed, lines, index + 1, lead);
        }
        return next;
    }

    private static int scanEnumeration(
            final RequirementIndex parsed, final String[] lines, final int start, final RequirementIndex.Keyword lead) {
        int lineIndex = start;
        while (lineIndex < lines.length && Java8Strings.isEmptyAfterTrim(lines[lineIndex])) {
            lineIndex++;
        }
        final int next;
        if (lineIndex < lines.length && lines[lineIndex].trim().startsWith("|")) {
            next = scanTable(parsed, lines, lineIndex, lead);
        } else if (lineIndex < lines.length
                && LIST_MARKER.matcher(lines[lineIndex]).matches()) {
            next = scanList(parsed, lines, lineIndex, lead);
        } else {
            RequirementRecords.problem(
                    parsed, RequirementIndex.ProblemKind.EMPTY_ENUMERATION, start - 1, "열거 줄 뒤에 목록이나 표가 없다");
            next = start;
        }
        return next;
    }

    private static int scanTable(
            final RequirementIndex parsed, final String[] lines, final int start, final RequirementIndex.Keyword lead) {
        int lineIndex = start;
        int row = 0;
        while (lineIndex < lines.length && lines[lineIndex].trim().startsWith("|")) {
            final String line = lines[lineIndex].trim();
            if (row == 1 && TABLE_SEPARATOR.matcher(line).matches()) {
                row++;
                lineIndex++;
                continue;
            }
            if (row == 0) {
                RequirementRecords.scanPlain(parsed, lines[lineIndex], lineIndex);
            } else {
                RequirementRecords.scanItem(parsed, oneLine(lines[lineIndex]), lineIndex, lead);
            }
            row++;
            lineIndex++;
        }
        return lineIndex;
    }

    private static int scanList(
            final RequirementIndex parsed, final String[] lines, final int start, final RequirementIndex.Keyword lead) {
        int lineIndex = start;
        while (lineIndex < lines.length && LIST_MARKER.matcher(lines[lineIndex]).matches()) {
            int end = lineIndex + 1;
            while (end < lines.length && continuesItem(lines, end)) {
                end++;
            }

            int last = end;
            while (last > lineIndex + 1 && Java8Strings.isEmptyAfterTrim(lines[last - 1])) {
                last--;
            }
            final String[] item = copiedLines(last - lineIndex);
            System.arraycopy(lines, lineIndex, item, 0, item.length);
            RequirementRecords.scanItem(parsed, item, lineIndex, lead);
            lineIndex = end;
        }
        return lineIndex;
    }

    private static boolean continuesItem(final String[] lines, final int index) {
        final String line = lines[index];
        boolean continues = line.startsWith(" ") || line.startsWith("\t");
        if (Java8Strings.isEmptyAfterTrim(line)) {
            int next = index + 1;
            while (next < lines.length && Java8Strings.isEmptyAfterTrim(lines[next])) {
                next++;
            }
            continues =
                    next < lines.length && lines[next].startsWith(" ") && !Java8Strings.isEmptyAfterTrim(lines[next]);
        }
        return continues;
    }

    private static String[] oneLine(final String line) {
        return new String[] {line};
    }

    private static String[] copiedLines(final int length) {
        return new String[length];
    }
}
