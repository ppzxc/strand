package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class ConnectionAdmission {
    private ConnectionAdmission() {}

    static @Nullable Resource admit(final ConnectionBudgets budgets, final ProgressSpace space) {
        final Resource denied;
        if (budgets.tryReserveOwner(Resource.PREPARING_CONNECTIONS, 1)) {
            denied = admitTotal(budgets, space);
        } else {
            denied = Resource.PREPARING_CONNECTIONS;
        }
        return denied;
    }

    static void cancelAdmission(final ConnectionBudgets budgets, final ProgressSpace space) {
        releaseProgress(budgets, space, progressKinds().length);
        budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
    }

    static void releaseProgress(final ConnectionBudgets budgets, final ProgressSpace space, final int count) {
        final Resource[] kinds = progressKinds();
        final long[] amounts = progressAmounts(space);
        for (int i = 0; i < count; i++) {
            budgets.release(kinds[i], amounts[i]);
        }
    }

    static Resource[] progressKinds() {
        return new Resource[] {
            Resource.FRAME_ASSEMBLY_BYTES,
            Resource.CONTROL_OUTPUT_BYTES,
            Resource.RESULT_EVENT_BYTES,
            Resource.TLS_PLAINTEXT_BYTES,
            Resource.TLS_CIPHERTEXT_BYTES,
            Resource.TLS_CONTROL_BYTES
        };
    }

    private static @Nullable Resource admitTotal(final ConnectionBudgets budgets, final ProgressSpace space) {
        final Resource denied;
        if (budgets.tryReserveOwner(Resource.TOTAL_CONNECTIONS, 1)) {
            denied = reserveProgress(budgets, space);
            releaseAdmission(budgets, denied);
        } else {
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
            denied = Resource.TOTAL_CONNECTIONS;
        }
        return denied;
    }

    private static @Nullable Resource reserveProgress(final ConnectionBudgets budgets, final ProgressSpace space) {
        final Resource[] kinds = progressKinds();
        final long[] amounts = progressAmounts(space);
        Resource failed = null;
        for (int i = 0; i < kinds.length && failed == null; i++) {
            if (!budgets.tryReserve(kinds[i], amounts[i])) {
                releaseProgress(budgets, space, i);
                failed = kinds[i];
            }
        }
        return failed;
    }

    private static void releaseAdmission(final ConnectionBudgets budgets, final @Nullable Resource denied) {
        if (denied != null) {
            budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
        }
    }

    private static long[] progressAmounts(final ProgressSpace space) {
        return new long[] {
            space.frameAssembly(),
            space.controlOutput(),
            space.resultEvent(),
            space.tlsPlaintext(),
            space.tlsCiphertext(),
            space.tlsControl()
        };
    }
}
