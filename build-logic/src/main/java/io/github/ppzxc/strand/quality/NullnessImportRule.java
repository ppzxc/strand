package io.github.ppzxc.strand.quality;

import com.google.common.collect.ImmutableSet;
import net.sourceforge.pmd.lang.java.ast.ASTImportDeclaration;
import net.sourceforge.pmd.lang.java.rule.AbstractJavaRule;
import net.sourceforge.pmd.reporting.RuleContext;
import org.jspecify.annotations.NullMarked;

/// Requires JSpecify for nullness annotations.
@NullMarked
public final class NullnessImportRule extends AbstractJavaRule {
    private static final ImmutableSet<String> NULLNESS_ANNOTATIONS = ImmutableSet.of(
            "CheckForNull",
            "NonNull",
            "Nonnull",
            "NonNullApi",
            "NonNullFields",
            "NotNull",
            "NullMarked",
            "NullUnmarked",
            "Nullable",
            "ParametersAreNonnullByDefault",
            "UnknownNullability");

    @Override
    public Object visit(final ASTImportDeclaration declaration, final Object data) {
        final String importedName = declaration.getImportedName();
        final String simpleName = declaration.getImportedSimpleName();
        final boolean jspecify = importedName.startsWith("org.jspecify.annotations.");
        final boolean knownNullnessType = simpleName != null && NULLNESS_ANNOTATIONS.contains(simpleName);

        if (!jspecify && knownNullnessType) {
            ((RuleContext) data).addViolation(declaration);
        }
        return super.visit(declaration, data);
    }
}
