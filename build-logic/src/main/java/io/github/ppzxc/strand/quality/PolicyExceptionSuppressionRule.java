package io.github.ppzxc.strand.quality;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import net.sourceforge.pmd.lang.ast.Node;
import net.sourceforge.pmd.lang.java.ast.ASTAnnotation;
import net.sourceforge.pmd.lang.java.ast.ASTBodyDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTCompilationUnit;
import net.sourceforge.pmd.lang.java.ast.ASTMemberValue;
import net.sourceforge.pmd.lang.java.ast.ASTStringLiteral;
import net.sourceforge.pmd.lang.java.rule.AbstractJavaRule;
import net.sourceforge.pmd.reporting.RuleContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Requires each analyzer suppression to have one matching, reviewed policy record.
@NullMarked
public final class PolicyExceptionSuppressionRule extends AbstractJavaRule {
    private static final String POLICY_EXCEPTION = "PolicyException";
    private static final String POLICY_EXCEPTIONS = "PolicyExceptions";
    private static final String FB_SUPPRESS = "SuppressFBWarnings";
    private static final String SUPPRESS_WARNINGS = "SuppressWarnings";

    private enum Difference {
        MISSING_EXCEPTION,
        UNUSED_EXCEPTION
    }

    @Override
    public Object visit(final ASTCompilationUnit compilationUnit, final Object data) {
        final Set<ASTBodyDeclaration> declarations = compilationUnit
                .descendants(ASTAnnotation.class)
                .toStream()
                .filter(annotation -> isSuppression(annotation)
                        || Objects.equals(annotation.getSimpleName(), POLICY_EXCEPTION)
                        || Objects.equals(annotation.getSimpleName(), POLICY_EXCEPTIONS))
                .map(PolicyExceptionSuppressionRule::enclosingDeclaration)
                .filter(declaration -> declaration != null)
                .collect(Collectors.toSet());

        for (final ASTBodyDeclaration declaration : declarations) {
            checkDeclaration(declaration, (RuleContext) data);
        }
        return super.visit(compilationUnit, data);
    }

    private static void checkDeclaration(final ASTBodyDeclaration declaration, final RuleContext context) {
        final List<ASTAnnotation> annotations =
                declaration.descendants(ASTAnnotation.class).toList();
        final Map<String, Integer> suppressions = new ConcurrentHashMap<>();
        final Map<String, Integer> exceptions = new ConcurrentHashMap<>();
        final boolean invalidException = checkAnnotations(declaration, annotations, suppressions, exceptions);

        if (invalidException) {
            context.addViolationWithMessage(declaration, "Invalid @PolicyException fields");
        }
        reportDifference(declaration, context, suppressions, exceptions, Difference.MISSING_EXCEPTION);
        reportDifference(declaration, context, exceptions, suppressions, Difference.UNUSED_EXCEPTION);
    }

    private static boolean checkAnnotations(
            final ASTBodyDeclaration declaration,
            final List<ASTAnnotation> annotations,
            final Map<String, Integer> suppressions,
            final Map<String, Integer> exceptions) {
        boolean invalidException = false;
        for (final ASTAnnotation annotation : annotations) {
            if (Objects.equals(enclosingDeclaration(annotation), declaration)) {
                invalidException |= checkAnnotation(annotation, suppressions, exceptions);
            }
        }
        return invalidException;
    }

    private static boolean checkAnnotation(
            final ASTAnnotation annotation,
            final Map<String, Integer> suppressions,
            final Map<String, Integer> exceptions) {
        if (isSuppression(annotation)) {
            for (final ASTMemberValue value : annotation.getFlatValue("value")) {
                final String rule = ASTStringLiteral.class.isInstance(value)
                        ? ASTStringLiteral.class.cast(value).getConstValue()
                        : "<non-literal>";
                increment(suppressions, rule);
            }
        }
        return Objects.equals(annotation.getSimpleName(), POLICY_EXCEPTION) && checkException(annotation, exceptions);
    }

    private static boolean checkException(final ASTAnnotation annotation, final Map<String, Integer> exceptions) {
        final String rule = stringAttribute(annotation, "rule");
        final String reason = stringAttribute(annotation, "reason");
        final String approvedBy = stringAttribute(annotation, "approvedBy");
        final String reviewBy = stringAttribute(annotation, "reviewBy");
        boolean validReviewDate = reviewBy != null && !isEmptyAfterTrim(reviewBy);
        if (validReviewDate) {
            try {
                LocalDate.parse(reviewBy);
            } catch (DateTimeParseException invalidDate) {
                validReviewDate = false;
            }
        }
        if (rule != null) {
            increment(exceptions, rule);
        }
        return rule == null
                || reason == null
                || isEmptyAfterTrim(reason)
                || approvedBy == null
                || isEmptyAfterTrim(approvedBy)
                || !validReviewDate;
    }

    private static void reportDifference(
            final ASTBodyDeclaration declaration,
            final RuleContext context,
            final Map<String, Integer> actual,
            final Map<String, Integer> expected,
            final Difference kind) {
        for (final Map.Entry<String, Integer> entry : actual.entrySet()) {
            final int difference = entry.getValue() - expected.getOrDefault(entry.getKey(), 0);
            for (int index = 0; index < difference; index++) {
                final String message = kind == Difference.MISSING_EXCEPTION
                        ? "Missing @PolicyException for rule '" + entry.getKey() + "'"
                        : "Unused @PolicyException for rule '" + entry.getKey() + "'";
                context.addViolationWithMessage(declaration, message);
            }
        }
    }

    private static @Nullable ASTBodyDeclaration enclosingDeclaration(final ASTAnnotation annotation) {
        Node parent = annotation.getParent();
        while (parent != null && !ASTBodyDeclaration.class.isInstance(parent)) {
            parent = parent.getParent();
        }
        return ASTBodyDeclaration.class.cast(parent);
    }

    private static boolean isSuppression(final ASTAnnotation annotation) {
        return Objects.equals(annotation.getSimpleName(), SUPPRESS_WARNINGS)
                || Objects.equals(annotation.getSimpleName(), FB_SUPPRESS);
    }

    private static @Nullable String stringAttribute(final ASTAnnotation annotation, final String name) {
        final ASTMemberValue value = annotation.getAttribute(name);
        return ASTStringLiteral.class.isInstance(value)
                ? ASTStringLiteral.class.cast(value).getConstValue()
                : null;
    }

    private static void increment(final Map<String, Integer> values, final String value) {
        values.put(value, values.getOrDefault(value, 0) + 1);
    }

    private static boolean isEmptyAfterTrim(final String value) {
        int index = 0;
        while (index < value.length() && value.charAt(index) <= ' ') {
            index++;
        }
        return index == value.length();
    }
}
