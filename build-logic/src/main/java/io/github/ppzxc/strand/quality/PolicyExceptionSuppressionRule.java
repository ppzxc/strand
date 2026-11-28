package io.github.ppzxc.strand.quality;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private enum Difference {
        MISSING_EXCEPTION,
        UNUSED_EXCEPTION
    }

    private static final String POLICY_EXCEPTION = "PolicyException";
    private static final String POLICY_EXCEPTIONS = "PolicyExceptions";
    private static final String SUPPRESS_FB_WARNINGS = "SuppressFBWarnings";
    private static final String SUPPRESS_WARNINGS = "SuppressWarnings";

    @Override
    public Object visit(final ASTCompilationUnit compilationUnit, final Object data) {
        final Set<ASTBodyDeclaration> declarations = compilationUnit
                .descendants(ASTAnnotation.class)
                .toStream()
                .filter(annotation -> isSuppression(annotation)
                        || annotation.getSimpleName().equals(POLICY_EXCEPTION)
                        || annotation.getSimpleName().equals(POLICY_EXCEPTIONS))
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
        final Map<String, Integer> suppressions = new HashMap<>();
        final Map<String, Integer> exceptions = new HashMap<>();
        boolean invalidException = false;

        for (final ASTAnnotation annotation : annotations) {
            if (!Objects.equals(enclosingDeclaration(annotation), declaration)) {
                continue;
            }
            if (isSuppression(annotation)) {
                for (final ASTMemberValue value : annotation.getFlatValue("value")) {
                    if (ASTStringLiteral.class.isInstance(value)) {
                        increment(
                                suppressions, ASTStringLiteral.class.cast(value).getConstValue());
                    } else {
                        increment(suppressions, "<non-literal>");
                    }
                }
            } else if (annotation.getSimpleName().equals(POLICY_EXCEPTION)) {
                final String rule = stringAttribute(annotation, "rule");
                final String reason = stringAttribute(annotation, "reason");
                final String approvedBy = stringAttribute(annotation, "approvedBy");
                final String reviewBy = stringAttribute(annotation, "reviewBy");
                if (rule == null
                        || reason == null
                        || reason.trim().isEmpty()
                        || approvedBy == null
                        || approvedBy.trim().isEmpty()
                        || reviewBy == null
                        || reviewBy.trim().isEmpty()) {
                    invalidException = true;
                }
                if (reviewBy != null) {
                    try {
                        LocalDate.parse(reviewBy);
                    } catch (RuntimeException invalidDate) {
                        invalidException = true;
                    }
                }
                if (rule != null) {
                    increment(exceptions, rule);
                }
            }
        }

        if (invalidException) {
            context.addViolationWithMessage(declaration, "Invalid @PolicyException fields");
        }
        reportDifference(declaration, context, suppressions, exceptions, Difference.MISSING_EXCEPTION);
        reportDifference(declaration, context, exceptions, suppressions, Difference.UNUSED_EXCEPTION);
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
        return annotation.getSimpleName().equals(SUPPRESS_WARNINGS)
                || annotation.getSimpleName().equals(SUPPRESS_FB_WARNINGS);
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
}
