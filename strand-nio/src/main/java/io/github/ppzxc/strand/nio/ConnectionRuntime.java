package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import java.util.concurrent.Executor;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@NullMarked
final class ConnectionRuntime {
    final SerialExecutor executor;
    final Executor appExecutor;
    final ConnectionBudgets budgets;
    final ProgressSpace space;

    ConnectionRuntime(
            final SerialExecutor executor,
            final Executor appExecutor,
            final ConnectionBudgets budgets,
            final ProgressSpace space) {
        this.executor = executor;
        this.appExecutor = appExecutor;
        this.budgets = budgets;
        this.space = space;
    }

    void executeApplication(final Runnable task) {
        appExecutor.execute(task);
    }

    void executeConnection(final Runnable task) {
        executor.execute(task);
    }
}
