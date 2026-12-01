package io.github.ppzxc.strand.nio;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Extensions;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.internal.PreparationState;
import io.github.ppzxc.strand.core.internal.ReceiveProgress;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.Passage;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.TlsPassage;
import java.io.EOFException;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "NIO facade code intentionally depends on its private internal implementation package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class ConnectionEngine {

    static final int MAX_STEP_UNITS = 64;

    private static final long CLOSE_SLOTS = 1;

    private static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.nio");

    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final byte[] EMPTY = new byte[0];
    private static final long NO_DEADLINE = Long.MIN_VALUE;

    private static final Passage NOT_OPENED = new Passage() {
        @Override
        public Inbound await(long timeoutMs, boolean waitForRead, boolean waitForWrite) {
            return Inbound.none();
        }

        @Override
        public int writeBytes(byte[] bytes, int offset, int length) {
            return 0;
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "The not-opened passage has no transport to wake.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void wakeup() {}

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "The not-opened passage owns no resource to close.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void close() {}
    };

    private final NioStrandConnection facade;
    private final ConnectionParams params;
    private final CollectionSpace collectionSpace;
    private final Queue<Command> commands = new ConcurrentLinkedQueue<>();
    private final Thread thread;
    private final ResultCompletion<CloseNotice> closedResult;
    private final AtomicBoolean closeSubmitted = new AtomicBoolean();
    private final AtomicBoolean abortRequested = new AtomicBoolean();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicReference<Passage> openedPassage = new AtomicReference<>(NOT_OPENED);
    private final AtomicReference<@Nullable RequestHandler> activeHandler = new AtomicReference<>();

    private final AtomicBoolean handlerPrepared = new AtomicBoolean();

    private PreparationStage stage;
    private final PreparationState preparation = new PreparationState();
    private static final long EARLY_OVERHEAD = 64;

    private final Deque<Event> earlyRequests = new ArrayDeque<>();

    private @Nullable Endpoint loopEndpoint;

    private boolean releasedNotified;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This map is mutated and read only by the connection-owner thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, OutgoingEntry> pending = new HashMap<>();

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This map is mutated and read only by the connection-owner thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, IncomingRequest> incoming = new HashMap<>();

    private CloseNotice finalNotice = CloseNotice.disconnected(null);

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This map is mutated and read only by the connection-owner thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Long, HeldBytes> heldBytes = new HashMap<>();

    ConnectionEngine(final NioStrandConnection facade, final ConnectionParams params) {
        this.facade = facade;
        this.params = params;
        this.stage =
                params.role() == ConnectionParams.Role.CLIENT ? PreparationStage.CONNECTION : PreparationStage.SECURITY;
        this.collectionSpace = CollectionSpace.of(
                ProgressSpace.eventSlots(usageLimit(Resource.RESULT_EVENT_BYTES), params.maxFrameSize),
                ProgressSpace.outputSlots(usageLimit(Resource.CONTROL_OUTPUT_BYTES)));

        this.closedResult = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget(),
                new ObservationBudget(CLOSE_SLOTS));
        this.thread = new Thread(this::run, "strand-nio-connection");
        this.thread.setDaemon(true);
    }

    private long usageLimit(final Resource resource) {
        return params.budgets().usage(resource).limit();
    }

    void start() {
        params.bindAttempt(this);
        thread.start();
    }

    static @Nullable Resource admit(final ConnectionBudgets budgets, final ProgressSpace space) {
        if (!budgets.tryReserveOwner(Resource.PREPARING_CONNECTIONS, 1)) {
            return Resource.PREPARING_CONNECTIONS;
        }
        if (!budgets.tryReserveOwner(Resource.TOTAL_CONNECTIONS, 1)) {
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
            return Resource.TOTAL_CONNECTIONS;
        }
        final Resource failed = reserveProgress(budgets, space);
        if (failed != null) {
            budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
        }
        return failed;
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
        for (int i = 0; i < kinds.length; i++) {
            if (!budgets.tryReserve(kinds[i], amounts[i])) {
                releaseProgress(budgets, space, i);
                return kinds[i];
            }
        }
        return null;
    }

    static void cancelAdmission(final ConnectionBudgets budgets, final ProgressSpace space) {
        releaseProgress(budgets, space, progressKinds().length);
        budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
    }

    private static void releaseProgress(final ConnectionBudgets budgets, final ProgressSpace space, final int count) {
        final Resource[] kinds = progressKinds();
        final long[] amounts = progressAmounts(space);
        for (int i = 0; i < count; i++) {
            budgets.release(kinds[i], amounts[i]);
        }
    }

    private static final class HeldBytes {
        final Resource resource;
        final long amount;

        HeldBytes(final Resource resource, final long amount) {
            this.resource = resource;
            this.amount = amount;
        }
    }

    private void holdBytes(final long streamId, final Resource resource, final long amount) {
        if (amount > 0) {
            heldBytes.put(streamId, new HeldBytes(resource, amount));
        }
    }

    private void returnHeldBytes(final long streamId) {
        final HeldBytes held = heldBytes.remove(streamId);
        if (held != null) {
            params.budgets().release(held.resource, held.amount);
        }
    }

    private void returnAllHeldBytes() {
        for (final HeldBytes held : heldBytes.values()) {
            params.budgets().release(held.resource, held.amount);
        }
        heldBytes.clear();
    }

    private void releaseSlots() {
        dropEarlyRequests(false);
        returnAllHeldBytes();
        params.releasePreparationBytes();
        releaseProgress(params.budgets(), params.space, progressKinds().length);
        params.budgets().releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
        releasePreparingSlot();
    }

    private void releasePreparingSlot() {
        preparation.releaseSlot(() -> params.budgets().releaseOwner(Resource.PREPARING_CONNECTIONS, 1));
    }

    ResourceUsage usage(final Resource resource) {
        return params.budgets().usage(resource);
    }

    Result<CloseNotice> closed() {
        return closedResult;
    }

    void close() {
        if (closeSubmitted.compareAndSet(false, true)) {
            submit(new EndpointCall(endpoint -> endpoint.close(ErrorCode.NO_ERROR)));
        }
    }

    void expireCredential() {
        requireServer("expireCredential");
        submit(new EndpointCall(Endpoint::credentialExpired));
    }

    void revokeCredential() {
        requireServer("revokeCredential");
        submit(new EndpointCall(Endpoint::credentialRevoked));
    }

    void closeExcessiveUse() {
        submit(new EndpointCall(endpoint -> endpoint.close(ErrorCode.EXCESSIVE_USE)));
    }

    private void requireServer(final String operation) {
        if (params.role() != ConnectionParams.Role.SERVER) {
            throw new IllegalStateException(operation + "은 서버 연결에서만 부를 수 있다");
        }
    }

    void abort() {
        abortRequested.set(true);
        wake();
    }

    void shutdownClose() {
        params.cancelAttempt();
        close();
    }

    void shutdownAbort() {
        params.cancelAttempt();
        abort();
    }

    void cancelAttempt() {
        submit(new CancelAttemptCommand());
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        final byte[] extensions = request.extensions().toWire();
        final long bytes = (long) request.payloadLength() + extensions.length;
        final long deadlineAt = options.deadline().isPresent()
                ? deadlineAfter(options.deadline().get())
                : NO_DEADLINE;
        final ResultCompletion<RequestResult> result = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());
        if (stopped.get()) {
            final OutgoingEntry rejected = new OutgoingEntry(result, request.type(), EMPTY, EMPTY, bytes, deadlineAt);
            rejected.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
            return new Handle(rejected);
        }

        final Resource exhausted = reserveOutgoing(bytes);
        if (exhausted != null) {
            final OutgoingEntry rejected = new OutgoingEntry(result, request.type(), EMPTY, EMPTY, bytes, deadlineAt);
            rejected.finishLocally(0, null, exhausted);
            return new Handle(rejected);
        }
        final OutgoingEntry entry =
                new OutgoingEntry(result, request.type(), extensions, request.payload(), bytes, deadlineAt);
        entry.reserved = true;
        submit(new RequestCommand(entry));
        return new Handle(entry);
    }

    private long deadlineAfter(final Duration duration) {
        long nanos;
        try {
            nanos = duration.toNanos();
        } catch (ArithmeticException e) {
            nanos = Long.MAX_VALUE;
        }
        return Saturating.add(params.nanoTime(), nanos);
    }

    private @Nullable Resource reserveOutgoing(final long bytes) {
        if (!params.budgets().tryReserve(Resource.OUTGOING_REQUESTS, 1)) {
            return Resource.OUTGOING_REQUESTS;
        }
        if (!params.budgets().tryReserve(Resource.OUTGOING_BYTES, bytes)) {
            params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
            return Resource.OUTGOING_BYTES;
        }
        return null;
    }

    private void releaseOutgoing(final long bytes) {
        params.budgets().release(Resource.OUTGOING_BYTES, bytes);
        params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
    }

    Result<ResponseAcceptance> respond(final IncomingRequest request, final int status, final byte[] body) {
        final IncomingState state = request.state();
        final ResultCompletion<ResponseAcceptance> result = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());

        final ResponseAcceptance ended = state.endedAcceptance();
        if (ended != null) {
            result.complete(ended);
            return result;
        }

        if (!state.tryStartResponding()) {
            result.complete(ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
            return result;
        }
        if (!params.budgets().tryReserve(Resource.RESPONSE_BYTES, body.length)) {
            state.stopResponding();

            final ResponseAcceptance nowEnded = state.endedAcceptance();
            result.complete(
                    nowEnded != null ? nowEnded : ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES));
            return result;
        }
        submit(new RespondCommand(state, status, body.clone(), result));
        return result;
    }

    private final class Handle implements RequestHandle {
        private final OutgoingEntry entry;
        private final AtomicBoolean cancelSubmitted = new AtomicBoolean();

        Handle(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public Result<RequestResult> result() {
            return entry.result;
        }

        @Override
        public void cancel() {
            if (!entry.isDone() && cancelSubmitted.compareAndSet(false, true)) {
                submit(new CancelCommand(entry));
            }
        }
    }

    private interface Command {
        void execute(Loop loop);

        void abandon();
    }

    private static final class EndpointCall implements Command {
        private final Consumer<Endpoint> call;

        EndpointCall(final Consumer<Endpoint> call) {
            this.call = call;
        }

        @Override
        public void execute(final Loop loop) {
            call.accept(loop.endpoint());
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "Abandoning an endpoint call owns no resource and performs no callback.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void abandon() {}
    }

    private final class RequestCommand implements Command {
        private final OutgoingEntry entry;

        RequestCommand(final OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final Loop loop) {
            loop.advanceClock();
            long remainingMs = 0;
            if (entry.deadlineAtNanos != NO_DEADLINE) {
                final long remaining = entry.deadlineAtNanos - params.nanoTime();
                if (remaining <= 0) {

                    entry.finish(Status.DEADLINE_EXCEEDED, Certainty.NOT_PROCESSED, EMPTY);
                    return;
                }

                remainingMs = remaining / NANOS_PER_MILLI + 1;
            }
            try {
                final long ticket = loop.endpoint().request(entry.type, entry.payload, remainingMs, entry.extensions);
                entry.releaseBody();
                entry.ticket = ticket;
                pending.put(ticket, entry);
            } catch (IllegalArgumentException e) {

                entry.finishLocally(0, null, Resource.PEER_FRAME_SIZE);
            }
        }

        @Override
        public void abandon() {
            entry.finishLocally(Status.UNAVAILABLE, Certainty.NOT_PROCESSED, null);
        }
    }

    private static final class CancelCommand implements Command {
        private final ConnectionEngine.OutgoingEntry entry;

        CancelCommand(final ConnectionEngine.OutgoingEntry entry) {
            this.entry = entry;
        }

        @Override
        public void execute(final Loop loop) {

            loop.endpoint().cancelRequest(entry.ticket);
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "Abandoning a queued cancellation owns no resource.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void abandon() {}
    }

    private final class RespondCommand implements Command {
        private final IncomingState state;
        private final int status;
        private final byte[] body;
        private final ResultCompletion<ResponseAcceptance> result;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "respond clones the body before queuing; this command exclusively owns that copy.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        RespondCommand(
                final IncomingState state,
                final int status,
                final byte[] body,
                final ResultCompletion<ResponseAcceptance> result) {
            this.state = state;
            this.status = status;
            this.body = body;
            this.result = result;
        }

        @Override
        public void execute(final Loop loop) {
            ResponseAcceptance acceptance;
            boolean accepted = false;
            try {
                if (state.responded) {

                    acceptance = ResponseAcceptance.alreadyResponded();
                } else if (loop.endpoint().respond(state.streamId, status, body)) {
                    state.responded = true;
                    accepted = true;
                    acceptance = ResponseAcceptance.accepted();
                } else {

                    acceptance = ResponseAcceptance.requestEnded();
                    returnIncoming(state);
                }
            } catch (IllegalArgumentException e) {

                assert status >= 0 && status <= 16 : "검증을 지난 status여야 한다: " + status;

                acceptance = ResponseAcceptance.resourceExhausted(Resource.PEER_FRAME_SIZE);
            }
            if (accepted) {

                holdBytes(state.streamId, Resource.RESPONSE_BYTES, body.length);
            } else {
                params.budgets().release(Resource.RESPONSE_BYTES, body.length);
            }

            state.stopResponding();
            if (accepted) {
                finishIncoming(state, RequestEnd.responseAccepted());
            }
            result.complete(acceptance);
        }

        @Override
        public void abandon() {
            params.budgets().release(Resource.RESPONSE_BYTES, body.length);
            state.stopResponding();
            result.complete(ResponseAcceptance.requestEnded());
        }
    }

    private static final class CancelAttemptCommand implements Command {
        @Override
        public void execute(final Loop loop) {
            loop.cancelAttempt();
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "Connection teardown already owns cancellation cleanup for an abandoned command.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void abandon() {}
    }

    private final class AuthenticationCompleteCommand implements Command {
        private final long authenticationId;
        private final AuthenticationResult result;
        private final @Nullable Throwable failure;

        AuthenticationCompleteCommand(
                final long authenticationId,
                final @Nullable AuthenticationResult result,
                final @Nullable Throwable failure) {
            this.authenticationId = authenticationId;
            this.result = result == null ? AuthenticationResult.unavailable() : result;
            this.failure = failure;
        }

        @Override
        public void execute(final Loop loop) {
            if (failure != null) {
                loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                failPreparation(PreparationStage.AUTHENTICATION, failure);
                return;
            }
            switch (result.kind()) {
                case ACCEPTED:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.PASS, result.lifetime());
                    facade.authenticated(
                            new AuthenticatedPeer(Objects.requireNonNull(result.principal()), params.peerAddress()));
                    startFactory(loop);
                    break;
                case REJECTED:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.REJECT);
                    failPreparation(PreparationStage.AUTHENTICATION, new AuthenticationRejectedException());
                    break;
                default:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                    failPreparation(PreparationStage.AUTHENTICATION, new IllegalStateException("인증 서비스를 쓸 수 없다"));
                    break;
            }
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason = "Authentication work releases its reservation before completion is queued.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void abandon() {}
    }

    private final class FactoryCompleteCommand implements Command {
        private final @Nullable PreparedHandler prepared;
        private final @Nullable Throwable failure;

        FactoryCompleteCommand(final @Nullable PreparedHandler prepared, final @Nullable Throwable failure) {
            this.prepared = prepared;
            this.failure = failure;
        }

        @Override
        public void execute(final Loop loop) {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                final Throwable cause = failure == null ? new IllegalStateException("팩터리가 핸들러를 돌려주지 않았다") : failure;
                failPreparation(PreparationStage.HANDLER_FACTORY, cause);
                loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
                return;
            }
            if (!preparation.isPreparing() || loop.closedSeen) {

                dispose(handler);
                return;
            }
            if (preparation.finish()) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                publishReady(loop, handler.handler());
            } else {
                dispose(handler);
            }
        }

        @Override
        public void abandon() {
            final PreparedHandler handler = prepared;
            if (handler == null) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
            } else {
                dispose(handler);
            }
        }
    }

    private void dispose(final PreparedHandler handler) {
        try {
            params.executeApplication(() -> {
                try {
                    handler.dispose();
                } finally {
                    params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
                }
            });
        } catch (RuntimeException | Error e) {

            final UnreleasedHandlers registry = params.unreleased;
            if (registry == null) {
                params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
            } else {
                registerUnreleasedHandler(
                        registry, handler, () -> params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1));
            }
        }
    }

    private static void registerUnreleasedHandler(
            final UnreleasedHandlers registry, final PreparedHandler handler, final Runnable released) {
        registry.add(new UnreleasedHandler(handler, registry, released));
    }

    private void submit(final Command command) {
        commands.add(command);
        wake();
        if (stopped.get()) {
            abandonRemaining();
        }
    }

    private void abandonRemaining() {
        Command command = commands.poll();
        while (command != null) {
            command.abandon();
            command = commands.poll();
        }
    }

    private void wake() {
        Objects.requireNonNull(openedPassage.get()).wakeup();
    }

    private void failPreparation(final PreparationStage failedStage, final Throwable cause) {
        if (preparation.finish()) {
            dropEarlyRequests(true);
            confirmAttempt();
            releasePreparingSlot();
            final PreparationFailure failure = new PreparationFailure(params.peerAddress(), failedStage, cause);
            notifyFailed(failure);
        }
    }

    private void confirmAttempt() {
        params.confirmAttempt();
    }

    private void completeReleased() {
        if (releasedNotified) {
            return;
        }
        releasedNotified = params.completeReleased();
    }

    private void notifyReady(final Loop loop) {
        try {
            params.executeApplication(() -> params.notifyReady(facade));
        } catch (RuntimeException | Error e) {
            if (params.role() == ConnectionParams.Role.CLIENT) {

                loop.abandon();
                params.notifyRejected(new PreparationFailure(params.peerAddress(), stage, e));
            }
        }
    }

    private void notifyFailed(final PreparationFailure failure) {
        try {
            params.executeApplication(() -> params.notifyFailed(failure));
        } catch (RuntimeException | Error e) {
            failure.cause().addSuppressed(e);
            params.notifyRejected(failure);
        }
    }

    private void activate(final Loop loop, final @Nullable RequestHandler handler) {
        if (preparation.finish()) {
            publishReady(loop, handler);
        }
    }

    private void publishReady(final Loop loop, final @Nullable RequestHandler handler) {
        activeHandler.set(handler);
        handlerPrepared.set(true);
        confirmAttempt();
        releasePreparingSlot();
        completeReleased();
        notifyReady(loop);
        for (Event early = earlyRequests.poll(); early != null; early = earlyRequests.poll()) {
            params.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
            onRequestReceived(loop, early);
        }
    }

    private static long earlyCost(final Event event) {
        return (long) event.body().length + event.extensions().length + EARLY_OVERHEAD;
    }

    private boolean holdEarlyRequest(final Event event) {
        if (!preparation.isPreparing() || !params.budgets().tryReserve(Resource.PREPARATION_BYTES, earlyCost(event))) {
            return false;
        }
        earlyRequests.add(event);
        return true;
    }

    private void dropEarlyRequests(final boolean refuse) {
        final Endpoint endpoint = loopEndpoint;
        for (Event early = earlyRequests.poll(); early != null; early = earlyRequests.poll()) {
            if (refuse && endpoint != null) {
                endpoint.refuseRequest(early.streamId());
            }
            params.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
        }
    }

    private void startFactory(final Loop loop) {
        if (!preparation.isPreparing()) {

            return;
        }
        final ConnectionHandlerFactory factory = params.factory;
        if (factory == null) {
            activate(loop, params.handler);
            return;
        }
        stage = PreparationStage.HANDLER_FACTORY;
        if (!params.budgets().tryReserveOwner(Resource.FACTORY_TASKS, 1)) {
            failPreparation(PreparationStage.HANDLER_FACTORY, new ResourceExhaustedException(Resource.FACTORY_TASKS));
            loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
            return;
        }
        try {
            params.executeConnection(() -> runFactory(factory));
        } catch (RuntimeException | Error e) {
            params.budgets().releaseOwner(Resource.FACTORY_TASKS, 1);
            failPreparation(PreparationStage.HANDLER_FACTORY, e);
            loop.endpoint().close(ErrorCode.INTERNAL_ERROR);
        }
    }

    private void runFactory(final ConnectionHandlerFactory factory) {
        PreparedHandler prepared = null;
        Throwable failure = null;
        try {
            prepared = factory.create(facade);
        } catch (Throwable t) {
            failure = t;
        }
        submit(new FactoryCompleteCommand(prepared, failure));
    }

    private void runAuthentication(
            final long authenticationId,
            final Credentials credentials,
            final CredentialVerifier verifier,
            final long retained) {
        AuthenticationResult result = null;
        Throwable failure = null;
        try {
            result = verifier.verify(credentials);
        } catch (Throwable t) {
            failure = t;
        } finally {
            params.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
            params.budgets().release(Resource.PREPARATION_BYTES, retained);
        }
        submit(new AuthenticationCompleteCommand(authenticationId, result, failure));
    }

    private void onRequestReceived(final Loop loop, final Event event) {
        final long streamId = event.streamId();
        final byte[] body = event.body();
        final byte[] wireExtensions = event.extensions();
        if (!handlerPrepared.get()) {

            if (!holdEarlyRequest(event)) {
                loop.endpoint().refuseRequest(streamId);
            }
            return;
        }
        final RequestHandler handler = activeHandler.get();
        if (handler == null) {

            loop.endpoint().respond(streamId, Status.UNIMPLEMENTED, EMPTY);
            return;
        }
        final long bytes = (long) body.length + wireExtensions.length;
        if (!reserveIncoming(bytes)) {

            loop.endpoint().refuseRequest(streamId);
            return;
        }
        final ResultCompletion<RequestEnd> ended = new ResultCompletion<>(
                params.executor,
                params.budgets().observationBudget(),
                params.budgets().ownerObservationBudget());
        final IncomingState state = new IncomingState(streamId, bytes, ended);
        final IncomingRequest request = new IncomingRequest(
                this, facade, state, event.type(), Extensions.fromWire(wireExtensions), body, ended);
        incoming.put(streamId, request);
        try {
            params.executeConnection(() -> runHandler(request, handler));
        } catch (RuntimeException | Error e) {

            incoming.remove(streamId);
            state.handlerSettled();
            returnIncoming(state);
            params.budgets().release(Resource.HANDLER_TASKS, 1);
            loop.endpoint().refuseRequest(streamId);
        }
    }

    private void onRequestReset(final Event event) {
        if (earlyRequests.removeIf(early -> {
            final boolean same = early.streamId() == event.streamId();
            if (same) {
                params.budgets().release(Resource.PREPARATION_BYTES, earlyCost(early));
            }
            return same;
        })) {
            return;
        }
        final IncomingRequest request = incoming.get(event.streamId());
        if (request != null) {
            finishIncoming(
                    request.state(), RequestEnd.peerReset(event.resetErrorCode().getAsLong()));
        }
    }

    private boolean reserveIncoming(final long bytes) {
        if (!params.budgets().tryReserve(Resource.INCOMING_REQUESTS, 1)) {
            return false;
        }
        if (!params.budgets().tryReserve(Resource.INCOMING_BYTES, bytes)) {
            params.budgets().release(Resource.INCOMING_REQUESTS, 1);
            return false;
        }
        if (!params.budgets().tryReserve(Resource.HANDLER_TASKS, 1)) {
            params.budgets().release(Resource.INCOMING_BYTES, bytes);
            params.budgets().release(Resource.INCOMING_REQUESTS, 1);
            return false;
        }
        return true;
    }

    private void returnIncoming(final IncomingState state) {
        if (state.claimCountReturn()) {
            params.budgets().release(Resource.INCOMING_REQUESTS, 1);
        }
        returnIncomingBytes(state);
    }

    private void returnIncomingBytes(final IncomingState state) {
        if (state.claimBytesReturn()) {
            params.budgets().release(Resource.INCOMING_BYTES, state.reservedBytes);
        }
    }

    private void finishIncoming(final IncomingState state, final RequestEnd end) {
        incoming.remove(state.streamId);
        returnIncoming(state);
        state.finish(end);
    }

    private void runHandler(final IncomingRequest request, final RequestHandler handler) {
        try {
            if (request.ended().isDone() || stopped.get()) {
                return;
            }
            handler.handle(request);
        } catch (Throwable t) {

            diagnoseHandlerFailure(request, t);
            request.respond(Status.INTERNAL, EMPTY);
        } finally {
            request.state().handlerSettled();
            returnIncomingBytes(request.state());
            params.budgets().release(Resource.HANDLER_TASKS, 1);
        }
    }

    @SuppressWarnings("EmptyCatch")
    @PolicyException(
            rule = "EmptyCatch",
            reason = "Logging is best effort and must not replace the original handler failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void diagnoseHandlerFailure(final IncomingRequest request, final Throwable failure) {
        try {
            if (LOGGER.isLoggable(Level.WARNING)) {
                LOGGER.log(Level.WARNING, "받은 요청 핸들러가 예외를 던졌다(type=" + request.type() + ")", sanitizedFailure(failure));
            }
        } catch (RuntimeException ignored) {

        }
    }

    @SuppressWarnings({"PMD.LooseCoupling", "PMD.AvoidInstantiatingObjectsInLoops"})
    @PolicyException(
            rule = "PMD.LooseCoupling",
            reason = "The cycle detector needs identity-map semantics while traversing Throwable causes.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason = "Each Throwable cause needs an independent sanitized copy to preserve the cause chain.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Throwable sanitizedFailure(final Throwable failure) {
        final Throwable copy = new Throwable(failure.getClass().getName());
        copy.setStackTrace(failure.getStackTrace());
        final IdentityHashMap<Throwable, Boolean> seen = new IdentityHashMap<>();
        seen.put(failure, Boolean.TRUE);
        Throwable tail = copy;
        for (Throwable cause = failure.getCause();
                cause != null && !seen.containsKey(cause);
                cause = cause.getCause()) {
            seen.put(cause, Boolean.TRUE);
            final Throwable causeCopy = new Throwable(cause.getClass().getName());
            causeCopy.setStackTrace(cause.getStackTrace());
            tail.initCause(causeCopy);
            tail = causeCopy;
        }
        return copy;
    }

    @SuppressWarnings("PMD.CloseResource")
    @PolicyException(
            rule = "PMD.CloseResource",
            reason =
                    "The passage is stored for cross-thread cancellation and is closed by teardown after the owner loop ends.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void run() {
        Throwable fatal = null;
        Loop loop = null;
        try {
            final Passage passage = open();
            openedPassage.set(passage);
            loop = new Loop(passage);
            loop.drive();
        } catch (IOException e) {
            failedToOpen(e);
        } catch (RuntimeException e) {

            fatal = e;
            if (loop != null) {
                loop.abort(e);
            } else {
                failedToOpen(e);
            }
        } finally {
            teardown(fatal);
        }
    }

    private Passage open() throws IOException {
        final long remaining = params.prepDeadlineAt - params.nanoTime();
        final Passage passage = params.openPassage(remaining);
        stage = passage instanceof TlsPassage ? PreparationStage.SECURITY : PreparationStage.HELLO;

        return params.wrapPassage(passage);
    }

    private void failedToOpen(final Throwable original) {

        final Throwable cause = params.attemptWasCancelled() ? new ConnectionAttemptCancelledException() : original;
        failPreparation(stage, cause);
        finalNotice = CloseNotice.disconnected(cause);
    }

    private void teardown(final @Nullable Throwable fatal) {
        try {
            Objects.requireNonNull(openedPassage.get()).close();
        } finally {
            stopped.set(true);
            try {
                abandonRemaining();
                failLeftovers();
                failPreparation(stage, fatal != null ? fatal : new IllegalStateException("연결이 준비 중에 끝났다"));
            } finally {
                releaseSlots();
                completeReleased();
                closedResult.complete(finalNotice);
                params.terminate();
            }
        }
    }

    private void failLeftovers() {
        pending.values().forEach(entry -> entry.finish(Status.UNAVAILABLE, Certainty.UNKNOWN, EMPTY));
        pending.clear();
        new ArrayList<>(incoming.values())
                .forEach(request -> finishIncoming(request.state(), RequestEnd.connectionEnd()));
    }

    private final class Loop {
        private final Endpoint coreEndpoint;
        final Passage passage;
        final long origin;
        long lastElapsed;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "Loop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "Loop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean finished;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "Loop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "Loop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private boolean abandoned;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "Loop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "Loop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean closedSeen;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "Loop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "Loop state is confined to the dedicated connection-owner thread; external callers enqueue commands and never read these fields.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private boolean transportGone;

        private boolean outputShutdown;

        @SuppressFBWarnings(
                value = "AT_NONATOMIC_64BIT_PRIMITIVE",
                justification = "The connection-owner thread alone writes and reads finishDeadline.")
        @PolicyException(
                rule = "AT_NONATOMIC_64BIT_PRIMITIVE",
                reason = "The connection-owner thread alone writes and reads finishDeadline.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private long finishDeadline;

        private @Nullable IOException ioFailure;
        private @Nullable Throwable endCause;
        private byte[] input = EMPTY;

        @SuppressFBWarnings(
                value = {"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE"},
                justification = "The connection-owner thread alone receives input and updates its position.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason = "The connection-owner thread alone receives input and updates its position.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @PolicyException(
                rule = "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
                reason = "The connection-owner thread alone receives input and updates its position.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private int inputPos;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification = "The connection-owner thread alone receives input and updates its position.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "processInput alone updates inputStalled while the connection-owner thread drives the passage.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private boolean inputStalled;

        private @Nullable EndpointOutput writing;
        private byte[] writingBytes = EMPTY;

        @SuppressFBWarnings(
                value = {"AT_STALE_THREAD_WRITE_OF_PRIMITIVE", "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE"},
                justification =
                        "writeOutputs alone updates writingOffset while the connection-owner thread drives the passage.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "writeOutputs alone updates writingOffset while the connection-owner thread drives the passage.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @PolicyException(
                rule = "AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE",
                reason =
                        "writeOutputs alone updates writingOffset while the connection-owner thread drives the passage.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private int writingOffset;

        Loop(final Passage passage) {
            this.passage = passage;
            this.origin = params.nanoTime();
            this.coreEndpoint = params.role() == ConnectionParams.Role.CLIENT
                    ? Endpoint.client(params.config)
                    : Endpoint.server(params.config);
            loopEndpoint = this.coreEndpoint;
        }

        void cancelAttempt() {
            if (preparation.isPreparing()) {
                final ConnectionAttemptCancelledException cancelled = new ConnectionAttemptCancelledException();
                endCause = cancelled;
                failPreparation(stage, cancelled);
                coreEndpoint.disconnect();
            }
        }

        Endpoint endpoint() {
            return coreEndpoint;
        }

        void drive() {
            runCommands();
            while (!finished) {
                step();
            }
            collectEvents();
        }

        private void step() {
            try {
                receive();
            } catch (IOException e) {
                transportFailed(e);
            }
            advanceClock();
            runCommands();
            if (abortRequested.get()) {
                coreEndpoint.disconnect();
                finished = true;
            }
            checkPreparation();
            collectEvents();
            try {
                writeOutputs();
            } catch (IOException e) {
                transportFailed(e);
            }
            collectEvents();
            finishClosing();
        }

        void advanceClock() {
            final long elapsed = Math.max(lastElapsed, params.nanoTime() - origin);
            lastElapsed = elapsed;
            coreEndpoint.advanceTo(elapsed);
        }

        private void runCommands() {
            Command command = commands.poll();
            while (command != null) {
                command.execute(this);
                command = commands.poll();
            }
        }

        private void receive() throws IOException {
            final boolean pendingInput = inputPos < input.length;
            final boolean readEnabled = !pendingInput && !backlogged();
            final boolean wantWrite = writing != null || coreEndpoint.nextOutput() != null || passage.pendingOutput();

            final Inbound inbound =
                    passage.await(pendingInput && !inputStalled ? 0 : waitLimitMs(), readEnabled, wantWrite);
            switch (inbound.kind()) {
                case BYTES:
                    input = inbound.data();
                    inputPos = 0;
                    break;
                case END:
                    transportFailed(new EOFException("상대가 연결을 끊었다"));
                    break;
                default:
                    break;
            }
            processInput();
        }

        private boolean backlogged() {
            return coreEndpoint.pendingOutputBytes()
                    > WriteQueueLimit.of(
                            coreEndpoint.peerMaxFrameSize(),
                            coreEndpoint.peerMaxConcurrentStreams(),
                            coreEndpoint.ownMaxConcurrentStreams(),
                            params.writeQueueBytes);
        }

        private void processInput() throws IOException {
            inputStalled = false;
            while (inputPos < input.length && !transportGone && !abandoned) {
                final ReceiveProgress progress = coreEndpoint.receiveBounded(
                        input, inputPos, input.length - inputPos, MAX_STEP_UNITS, collectionSpace);
                inputPos += progress.consumed();
                collectEvents();
                if (closedSeen) {

                    inputPos = input.length;
                    return;
                }
                if (progress.collectionRequired()) {
                    final boolean progressed = writeOutputs();
                    collectEvents();
                    if (!progressed) {

                        inputStalled = true;
                        return;
                    }
                } else if (progress.consumed() == 0) {
                    return;
                }
            }
        }

        private long waitLimitMs() {
            long limitNanos = Long.MAX_VALUE;
            final OptionalLong next = coreEndpoint.nextDeadlineNanos();
            if (next.isPresent()) {
                limitNanos = next.getAsLong() - (params.nanoTime() - origin);
            }
            if (preparation.isPreparing()) {
                limitNanos = Math.min(limitNanos, params.prepDeadlineAt - params.nanoTime());
            }
            if (closedSeen) {
                limitNanos = Math.min(limitNanos, finishDeadline - params.nanoTime());
            }
            if (limitNanos == Long.MAX_VALUE) {
                return -1;
            }
            if (limitNanos <= 0) {
                return 0;
            }
            final long millis = limitNanos / NANOS_PER_MILLI + 1;
            return Math.min(millis, Integer.MAX_VALUE);
        }

        @SuppressWarnings("PMD.NullAssignment")
        @PolicyException(
                rule = "PMD.NullAssignment",
                reason = "Clearing completed output releases its payload buffer from this loop.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private boolean writeOutputs() throws IOException {
            boolean progressed = false;
            for (; ; ) {
                final EndpointOutput output = coreEndpoint.nextOutput();
                if (output == null) {
                    writing = null;

                    returnAllHeldBytes();
                    return true;
                }
                if (writing == null || writing.id() != output.id()) {
                    writing = output;
                    writingBytes = output.readOnlyBytes();
                    writingOffset = 0;
                }
                final int remaining = writingBytes.length - writingOffset;
                final int count = passage.writeBytes(writingBytes, writingOffset, remaining);
                if (count > 0) {
                    coreEndpoint.outputProgress(output.id(), count);
                    writingOffset += count;
                    progressed = true;
                    if (writingOffset == writingBytes.length) {
                        returnHeldBytes(output.applicationStreamId());
                        writing = null;
                    }
                }
                if (count < remaining) {
                    return progressed;
                }
            }
        }

        private void collectEvents() {
            for (; ; ) {
                final List<Event> batch = coreEndpoint.drainEvents(1024);
                if (batch.isEmpty()) {
                    return;
                }
                for (final Event event : batch) {
                    dispatch(event);
                }
            }
        }

        void abandon() {
            abandoned = true;
            coreEndpoint.disconnect();
            finished = true;
        }

        private void dispatch(final Event event) {
            if (abandoned && event.kind() != Event.Kind.CLOSED && event.kind() != Event.Kind.RESULT) {
                return;
            }
            switch (event.kind()) {
                case RESULT:
                    onResult(event);
                    break;
                case REQUEST_RECEIVED:
                    onRequestReceived(this, event);
                    break;
                case REQUEST_RESET:
                    onRequestReset(event);
                    break;
                case AUTHENTICATED:
                    onClientAuthenticated(event);
                    break;
                case AUTHENTICATION_REQUIRED:
                    onAuthenticationRequired(event);
                    break;
                case CLOSED:
                    onClosed(event);
                    break;
            }
        }

        private void onResult(final Event event) {
            final OutgoingEntry entry = pending.remove(event.ticket().getAsLong());
            if (entry != null) {

                entry.finish(
                        event.status(),
                        map(event.certainty().get()),
                        event.body(),
                        isPartiallyWritten(event.streamId()) ? event.streamId() : OutgoingEntry.NO_STREAM);
            }
        }

        private boolean isPartiallyWritten(final long streamId) {
            return streamId > 0 && writing != null && writingOffset > 0 && writing.applicationStreamId() == streamId;
        }

        private void onClientAuthenticated(final Event event) {
            facade.announcedCredentialLifetime(event.credentialLifetime());
            final Object principal = principalOf();
            facade.authenticated(new AuthenticatedPeer(principal, params.peerAddress()));
            activate(this, params.handler);
        }

        private Object principalOf() {
            return passage instanceof TlsPassage
                    ? ((TlsPassage) passage).peerPrincipalOr(params.peerAddress())
                    : params.peerAddress();
        }

        private void onAuthenticationRequired(final Event event) {
            stage = PreparationStage.AUTHENTICATION;
            final CredentialVerifier verifier = Objects.requireNonNull(params.verifier);
            final long authenticationId = event.authenticationId();

            final long retained = (long) event.authenticationMechanism().get().length() + event.body().length;
            if (!params.budgets().tryReserve(Resource.PREPARATION_BYTES, retained)) {
                rejectAuthentication(authenticationId, new ResourceExhaustedException(Resource.PREPARATION_BYTES));
                return;
            }
            final Credentials credentials =
                    Credentials.of(event.authenticationMechanism().get(), event.body());
            if (!params.budgets().tryReserveOwner(Resource.AUTHENTICATION_TASKS, 1)) {
                params.budgets().release(Resource.PREPARATION_BYTES, retained);
                rejectAuthentication(authenticationId, new ResourceExhaustedException(Resource.AUTHENTICATION_TASKS));
                return;
            }
            try {
                params.executeConnection(() -> runAuthentication(authenticationId, credentials, verifier, retained));
            } catch (RuntimeException | Error e) {
                params.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
                params.budgets().release(Resource.PREPARATION_BYTES, retained);
                rejectAuthentication(authenticationId, e);
            }
        }

        private void rejectAuthentication(final long authenticationId, final Throwable cause) {
            coreEndpoint.completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
            failPreparation(PreparationStage.AUTHENTICATION, cause);
        }

        private void onClosed(final Event event) {
            final CloseReason reason = event.closeReason().get();
            final Throwable cause = ioFailure != null ? ioFailure : endCause;
            final CloseNotice notice = notice(reason, cause);
            finalNotice = notice;
            finishDeadline = Saturating.add(params.nanoTime(), params.closeFinishNanos);
            closedSeen = true;
            if (preparation.isPreparing()) {
                final PreparationStage failedStage =
                        isAuthenticationEnd(reason) ? PreparationStage.AUTHENTICATION : stage;
                failPreparation(failedStage, cause != null ? cause : new ConnectionEndedException(notice));
            }
            if (transportGone || reason.kind() == CloseReason.Kind.DISCONNECTED) {
                finished = true;
            }
        }

        private boolean isAuthenticationEnd(final CloseReason reason) {
            return reason.errorCode() == ErrorCode.UNAUTHENTICATED
                    || (params.role() == ConnectionParams.Role.CLIENT
                            && reason.errorCode() == ErrorCode.INTERNAL_ERROR
                            && peerSent(reason));
        }

        private CloseNotice notice(final CloseReason reason, final @Nullable Throwable cause) {
            switch (reason.kind()) {
                case CLOSE:
                    return CloseNotice.close(sender(reason));
                case ERROR_CLOSE:
                    return CloseNotice.errorClose(reason.errorCode(), sender(reason), cause);
                default:
                    return CloseNotice.disconnected(cause);
            }
        }

        private boolean peerSent(final CloseReason reason) {
            return reason.sender().equals(Optional.of(CloseReason.Sender.PEER));
        }

        private CloseNotice.Sender sender(final CloseReason reason) {
            return peerSent(reason) ? CloseNotice.Sender.PEER : CloseNotice.Sender.LOCAL;
        }

        private void transportFailed(final IOException cause) {
            transportGone = true;
            if (closedSeen) {
                finished = true;
                return;
            }
            if (ioFailure == null) {
                ioFailure = cause;
            }
            coreEndpoint.disconnect();
        }

        private void checkPreparation() {
            if (!preparation.isPreparing()) {
                return;
            }

            if (stage == PreparationStage.SECURITY && ((TlsPassage) passage).handshakeComplete()) {
                stage = PreparationStage.HELLO;
            }

            if (params.nanoTime() - params.prepDeadlineAt >= 0) {
                final PreparationDeadlineExceededException deadline = new PreparationDeadlineExceededException();
                endCause = deadline;
                failPreparation(stage, deadline);
                coreEndpoint.disconnect();
            }
        }

        private void finishClosing() {
            if (!closedSeen || finished) {
                return;
            }
            if (params.nanoTime() - finishDeadline >= 0) {
                finished = true;
                return;
            }
            if (!outputShutdown && writing == null && coreEndpoint.nextOutput() == null && !passage.pendingOutput()) {
                outputShutdown = true;
                passage.shutdownOutput();
            }
        }

        void abort(final Throwable original) {
            endCause = original;
            try {
                coreEndpoint.disconnect();
                collectEvents();
            } catch (RuntimeException e) {
                original.addSuppressed(e);
            }
        }
    }

    private static Certainty map(final io.github.ppzxc.strand.core.internal.Certainty certainty) {
        switch (certainty) {
            case RESPONSE:
                return Certainty.RESPONSE;
            case NOT_PROCESSED:
                return Certainty.NOT_PROCESSED;
            default:
                return Certainty.UNKNOWN;
        }
    }

    private final class OutgoingEntry {
        static final long NO_TICKET = -1L;
        static final long NO_STREAM = 0L;

        final ResultCompletion<RequestResult> result;
        final int type;

        byte[] extensions;

        byte[] payload;
        final long bytes;
        final long deadlineAtNanos;

        long ticket = NO_TICKET;

        @SuppressFBWarnings(
                value = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                justification =
                        "The API thread sets reserved before publishing RequestCommand; only its single queue consumer reads or clears it, and callers do not access this field.")
        @PolicyException(
                rule = "AT_STALE_THREAD_WRITE_OF_PRIMITIVE",
                reason =
                        "The API thread sets reserved before publishing RequestCommand; only its single queue consumer reads or clears it, and callers do not access this field.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        boolean reserved;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "Request and Extensions produce private copies before this entry takes ownership.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        OutgoingEntry(
                final ResultCompletion<RequestResult> result,
                final int type,
                final byte[] extensions,
                final byte[] payload,
                final long bytes,
                final long deadlineAtNanos) {
            this.result = result;
            this.type = type;
            this.extensions = extensions;
            this.payload = payload;
            this.bytes = bytes;
            this.deadlineAtNanos = deadlineAtNanos;
        }

        boolean isDone() {
            return result.isDone();
        }

        void finish(final int status, final Certainty certainty, final byte[] body) {
            finish(status, certainty, body, NO_STREAM);
        }

        void finish(final int status, final Certainty certainty, final byte[] body, final long heldStreamId) {
            releaseBody();
            if (heldStreamId != NO_STREAM && reserved) {
                reserved = false;
                params.budgets().release(Resource.OUTGOING_REQUESTS, 1);
                holdBytes(heldStreamId, Resource.OUTGOING_BYTES, bytes);
            } else {
                returnReservation();
            }
            result.complete(new RequestResult(status, certainty, body));
        }

        void finishLocally(final int status, final @Nullable Certainty certainty, final @Nullable Resource exhausted) {
            releaseBody();
            returnReservation();
            result.complete(
                    exhausted != null
                            ? RequestResult.resourceExhausted(exhausted)
                            : new RequestResult(status, Objects.requireNonNull(certainty), EMPTY));
        }

        void releaseBody() {
            extensions = EMPTY;
            payload = EMPTY;
        }

        private void returnReservation() {
            if (reserved) {
                reserved = false;
                releaseOutgoing(bytes);
            }
        }
    }
}
