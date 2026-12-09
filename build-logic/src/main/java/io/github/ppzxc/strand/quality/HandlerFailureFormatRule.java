package io.github.ppzxc.strand.quality;

import net.sourceforge.pmd.lang.java.ast.ASTMethodDeclaration;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class HandlerFailureFormatRule extends HandlerFailureLogRule {
    @Override
    protected boolean isValid(final ASTMethodDeclaration method) {
        return HandlerFailureLogSupport.hasApprovedMessage(method);
    }
}
