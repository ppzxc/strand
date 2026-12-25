package io.github.ppzxc.strand.nio;

class ConnectionParamsState {
    final ConnectionRuntime runtime;
    final ConnectionTiming timing;
    final ConnectionHandlers handlers;
    final AttemptControl attempts = new AttemptControl();
    final PreparationSignals signals;

    ConnectionParamsState(
            final ConnectionRuntime runtime,
            final ConnectionTiming timing,
            final ConnectionHandlers handlers,
            final ConnectionParams.PreparationObserver observer) {
        this.runtime = runtime;
        this.timing = timing;
        this.handlers = handlers;
        this.signals = new PreparationSignals(runtime.appExecutor, observer);
    }

    long maxFrameSize() {
        return timing.maxFrameSize;
    }

    long prepDeadlineAt() {
        return timing.prepDeadlineAt;
    }

    long closeFinishNanos() {
        return timing.closeFinishNanos;
    }

    long writeQueueBytes() {
        return timing.writeQueueBytes;
    }

    void bindAttempt(final ConnectionEngine engine) {
        attempts.bind(engine);
    }

    void cancelAttempt() {
        attempts.cancel();
    }

    boolean confirmAttempt() {
        return attempts.confirm();
    }

    void releasePreparationBytes() {
        attempts.releasePreparationBytes();
    }
}
