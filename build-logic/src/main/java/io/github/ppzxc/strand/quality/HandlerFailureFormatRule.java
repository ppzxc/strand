package io.github.ppzxc.strand.quality;

import net.sourceforge.pmd.lang.java.ast.ASTMethodDeclaration;
import org.jspecify.annotations.NullMarked;

/// Validates the approved format for request handler failure logs.
@NullMarked
public final class HandlerFailureFormatRule extends HandlerFailureLogRule {
    @Override
    protected boolean isValid(final ASTMethodDeclaration method) {
        return HandlerFailureLogSupport.hasApprovedMessage(method);
    }
}
