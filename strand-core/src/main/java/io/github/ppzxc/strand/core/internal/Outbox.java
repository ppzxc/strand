package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class Outbox {
    private @Nullable QueueNode head;
    private @Nullable QueueNode tail;
    private @Nullable QueueNode lastControl;
    private int nodeCount;
    private long queuedBytes;

    static final class QueueNode {
        final OutboundMessage message;
        final boolean application;

        long waitId = LivenessTimers.NO_WAIT;

        OwnRequestLedger.@Nullable Record owner;

        @Nullable
        QueueNode prev;

        @Nullable
        QueueNode next;

        QueueNode(final OutboundMessage message) {
            this.message = message;
            this.application = message.isApplication();
        }

        @Nullable
        QueueNode previousNode() {
            return prev;
        }

        void setPreviousNode(final @Nullable QueueNode value) {
            prev = value;
        }

        @Nullable
        QueueNode nextNode() {
            return next;
        }

        void setNextNode(final @Nullable QueueNode value) {
            next = value;
        }

        int messageLength() {
            return message.length();
        }

        OwnRequestLedger.@Nullable Record ledgerRecord() {
            return owner;
        }

        void setLedgerRecord(final OwnRequestLedger.@Nullable Record value) {
            owner = value;
        }
    }

    QueueNode addApplication(final OutboundMessage message) {
        final QueueNode node = new QueueNode(message);
        linkAfter(tail, node);
        return node;
    }

    QueueNode addControl(final OutboundMessage message) {
        final QueueNode node = new QueueNode(message);
        linkAfter(lastControl, node);
        lastControl = node;
        return node;
    }

    QueueNode addAfter(final QueueNode anchor, final OutboundMessage message) {
        final QueueNode node = new QueueNode(message);
        linkAfter(anchor, node);
        return node;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "Outbox nodes are linked by identity; value equality could unlink a different queued node.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void remove(final QueueNode node) {
        if (node.waitId != LivenessTimers.NO_WAIT) {
            throw new IllegalStateException("확인 대기가 붙은 노드는 거둘 수 없다: " + node.waitId);
        }
        final QueueNode before = node.previousNode();
        final QueueNode after = node.nextNode();
        if (before == null) {
            head = after;
        } else {
            before.setNextNode(after);
        }
        if (after == null) {
            tail = before;
        } else {
            after.setPreviousNode(before);
        }
        node.setPreviousNode(null);
        node.setNextNode(null);
        nodeCount--;
        queuedBytes -= node.messageLength();
        if (before == lastControl) {
            QueueNode cursor = before;
            QueueNode following = cursor == null ? head : cursor.nextNode();
            while (following != null && !following.application) {
                cursor = following;
                following = following.nextNode();
            }
            lastControl = cursor;
        }
    }

    int size() {
        return nodeCount;
    }

    long bytes() {
        return queuedBytes;
    }

    boolean isEmpty() {
        return nodeCount == 0;
    }

    void discard() {
        head = null;
        tail = null;
        lastControl = null;
        nodeCount = 0;
        queuedBytes = 0;
    }

    @Nullable
    QueueNode first() {
        return head;
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    @PolicyException(
            rule = "PMD.CompareObjectsWithEquals",
            reason = "lastControl must match the exact node removed from the linked queue.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void removeForWriting(final QueueNode node) {
        if (node == lastControl) {
            lastControl = node.previousNode();
        }
        node.waitId = LivenessTimers.NO_WAIT;
        remove(node);
    }

    private void linkAfter(final @Nullable QueueNode anchor, final QueueNode node) {
        final QueueNode after = anchor == null ? head : anchor.nextNode();
        node.setPreviousNode(anchor);
        node.setNextNode(after);
        if (anchor == null) {
            head = node;
        } else {
            anchor.setNextNode(node);
        }
        if (after == null) {
            tail = node;
        } else {
            after.setPreviousNode(node);
        }
        nodeCount++;
        queuedBytes += node.messageLength();
    }
}
