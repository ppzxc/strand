package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Reserves and releases the owner and progress budgets for one connection attempt. */
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Admission reserves NIO progress and budget types from the internal transport package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class ConnectionAdmission {
    private ConnectionAdmission() {
        throw new IllegalStateException("utility");
    }

    static @Nullable Resource admit(final ConnectionBudgets budgets, final ProgressSpace space) {
        if (!budgets.tryReserveOwner(Resource.PREPARING_CONNECTIONS, 1)) {
            return Resource.PREPARING_CONNECTIONS;
        }
        return admitTotal(budgets, space);
    }

    private static @Nullable Resource admitTotal(final ConnectionBudgets budgets, final ProgressSpace space) {
        if (budgets.tryReserveOwner(Resource.TOTAL_CONNECTIONS, 1)) {
            return retainTotal(budgets, space);
        }
        budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
        return Resource.TOTAL_CONNECTIONS;
    }

    private static @Nullable Resource retainTotal(final ConnectionBudgets budgets, final ProgressSpace space) {
        final Resource failed = reserveProgress(budgets, space);
        if (failed != null) {
            budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
        }
        return failed;
    }

    static void cancelAdmission(final ConnectionBudgets budgets, final ProgressSpace space) {
        releaseReservedProgress(budgets, space);
        budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
    }

    static void releaseReservedProgress(final ConnectionBudgets budgets, final ProgressSpace space) {
        releaseProgress(budgets, space, progressKinds().length);
    }

    private static Resource[] progressKinds() {
        return new Resource[] {
            Resource.FRAME_ASSEMBLY_BYTES,
            Resource.CONTROL_OUTPUT_BYTES,
            Resource.RESULT_EVENT_BYTES,
            Resource.TLS_PLAINTEXT_BYTES,
            Resource.TLS_CIPHERTEXT_BYTES,
            Resource.TLS_CONTROL_BYTES
        };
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

    private static @Nullable Resource reserveProgress(final ConnectionBudgets budgets, final ProgressSpace space) {
        final Resource[] kinds = progressKinds();
        final long[] amounts = progressAmounts(space);
        final int accepted = acceptedProgress(budgets, kinds, amounts);
        if (accepted < kinds.length) {
            releaseProgress(budgets, space, accepted);
        }
        return accepted < kinds.length ? kinds[accepted] : null;
    }

    private static int acceptedProgress(
            final ConnectionBudgets budgets, final Resource[] kinds, final long... amounts) {
        int accepted = 0;
        while (accepted < kinds.length && budgets.tryReserve(kinds[accepted], amounts[accepted])) {
            accepted++;
        }
        return accepted;
    }

    private static void releaseProgress(final ConnectionBudgets budgets, final ProgressSpace space, final int count) {
        final Resource[] kinds = progressKinds();
        final long[] amounts = progressAmounts(space);
        for (int i = 0; i < count; i++) {
            budgets.release(kinds[i], amounts[i]);
        }
    }
}
