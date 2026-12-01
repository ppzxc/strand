package io.github.ppzxc.strand.quality;

import java.util.Objects;
import net.sourceforge.pmd.lang.java.ast.ASTClassDeclaration;
import net.sourceforge.pmd.lang.java.ast.ASTCompilationUnit;
import net.sourceforge.pmd.lang.java.ast.ASTMethodDeclaration;
import net.sourceforge.pmd.lang.java.rule.AbstractJavaRule;
import net.sourceforge.pmd.reporting.RuleContext;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class HandlerFailureLogRule extends AbstractJavaRule {
    protected abstract boolean isValid(ASTMethodDeclaration method);

    @Override
    public Object visit(final ASTCompilationUnit compilationUnit, final Object data) {
        for (final ASTMethodDeclaration method : compilationUnit.descendants(ASTMethodDeclaration.class)) {
            final ASTClassDeclaration owner =
                    method.ancestors(ASTClassDeclaration.class).first();
            if (owner != null
                    && Objects.equals(owner.getSimpleName(), "ConnectionEngine")
                    && Objects.equals(method.getName(), "diagnoseHandlerFailure")
                    && !isValid(method)) {
                ((RuleContext) data).addViolation(method);
            }
        }
        return super.visit(compilationUnit, data);
    }
}
