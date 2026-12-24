package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.StrandChannel;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePart3 extends EnginePart2 {
    EnginePart3(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void failPreparation(final PreparationStage failedStage, final Throwable cause) {
        if (preparation.finish()) {
            early.drop(true);
            confirmAttempt();
            releasePreparingSlot();
            final PreparationFailure failure =
                    new PreparationFailure(connectionParams.peerAddress(), failedStage, cause);
            notifyFailed(failure);
        }
    }
}
