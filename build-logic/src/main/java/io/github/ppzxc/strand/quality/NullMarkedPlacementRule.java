package io.github.ppzxc.strand.quality;

import net.sourceforge.pmd.lang.java.ast.ASTAnnotation;
import net.sourceforge.pmd.lang.java.ast.ASTPackageDeclaration;
import net.sourceforge.pmd.lang.java.rule.AbstractJavaRule;
import net.sourceforge.pmd.reporting.RuleContext;

public final class NullMarkedPlacementRule extends AbstractJavaRule {
    private final String nullMarked;

    public NullMarkedPlacementRule() {
        super();
        this.nullMarked = "NullMarked";
    }

    @Override
    public Object visit(final ASTAnnotation node, final Object data) {
        if (this.nullMarked.equals(node.getSimpleName())
                && node.ancestors(ASTPackageDeclaration.class).isEmpty()) {
            ((RuleContext) data).addViolation(node);
        }
        return super.visit(node, data);
    }
}
