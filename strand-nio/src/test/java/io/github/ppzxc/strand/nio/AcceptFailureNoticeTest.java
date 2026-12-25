package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class AcceptFailureNoticeTest {
    private static final Throwable FIRST = new IllegalStateException("first");
    private static final Throwable SECOND = new IllegalStateException("second");
    private static final Throwable THIRD = new IllegalStateException("third");

    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final List<Throwable> notified = new ArrayList<>();
    private boolean rejecting;

    private final AcceptFailureNotice notice = new AcceptFailureNotice(this::submit, this::record);

    private void submit(final Runnable task) {
        if (rejecting) {
            throw new RejectedExecutionException("앱 실행기가 거절했다");
        }
        tasks.add(task);
    }

    private void record(final Throwable cause) {
        notified.add(cause);
        throw new IllegalStateException("콜백이 던진 예외", cause);
    }

    private void runTasks() {
        for (Runnable task = tasks.poll(); task != null; task = tasks.poll()) {
            task.run();
        }
    }

    @Test
    void onlyTheFirstFailureOfAStreakIsNotifiedUntilAnAcceptSucceedsEvenWhenTheCallbackThrows() {
        final SoftAssertions softly = new SoftAssertions();

        notice.failed(FIRST);
        softly.assertThat(notified).isEmpty();
        runTasks();
        notice.failed(SECOND);
        runTasks();
        softly.assertThat(notified).containsExactly(FIRST);

        notice.accepted();
        notice.failed(THIRD);
        runTasks();
        softly.assertThat(notified).containsExactly(FIRST, THIRD);
        softly.assertAll();
    }

    @Test
    void aFailureIsDroppedWhileANotificationIsInFlight() {
        notice.failed(FIRST);
        notice.accepted();
        notice.failed(SECOND);
        runTasks();
        notice.failed(THIRD);
        runTasks();

        assertThat(notified).containsExactly(FIRST, THIRD);
    }

    @Test
    void aRejectedNotificationIsRetriedAtTheNextFailure() {
        rejecting = true;
        notice.failed(FIRST);
        rejecting = false;
        notice.failed(SECOND);
        runTasks();

        assertThat(notified).containsExactly(SECOND);
    }
}
