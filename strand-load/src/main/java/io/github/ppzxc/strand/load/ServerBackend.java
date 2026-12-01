package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.CommentRequired")
@PolicyException(
        rule = "PMD.CommentRequired",
        reason = "Package-private load seams cannot gain comments under the approved source-comment policy.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
interface ServerBackend {
    int listen() throws ExecutionException, InterruptedException, TimeoutException;

    void shutdown() throws ExecutionException, InterruptedException, TimeoutException;
}
