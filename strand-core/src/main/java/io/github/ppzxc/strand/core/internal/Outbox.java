package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class Outbox {
    private Links links = new Links();

    private static final class Links {
        @Nullable
        QueueNode head;

        @Nullable
        QueueNode tail;

        @Nullable
        QueueNode lastControl;

        int nodeCount;

        long queuedBytes;

        Links() {
            // A new queue has no nodes.
        }

        @Nullable
        QueueNode getHead() {
            return head;
        }

        @Nullable
        QueueNode getTail() {
            return tail;
        }

        @Nullable
        QueueNode getLastControl() {
            return lastControl;
        }

        int getNodeCount() {
            return nodeCount;
        }

        long getQueuedBytes() {
            return queuedBytes;
        }

        void setLastControl(final @Nullable QueueNode node) {
            lastControl = node;
        }

        void linkAfter(final @Nullable QueueNode anchor, final QueueNode node) {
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

        @SuppressWarnings("PMD.CompareObjectsWithEquals")
        @PolicyException(
                rule = "PMD.CompareObjectsWithEquals",
                reason = "Outbox nodes are linked by identity; value equality could unlink a different queued node.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void unlink(final QueueNode node) {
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

        @SuppressWarnings("PMD.CompareObjectsWithEquals")
        @PolicyException(
                rule = "PMD.CompareObjectsWithEquals",
                reason = "lastControl must match the exact node removed from the linked queue.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        void forgetControl(final QueueNode node) {
            if (node == lastControl) {
                lastControl = node.previousNode();
            }
        }
    }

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
        links.linkAfter(links.getTail(), node);
        return node;
    }

    QueueNode addControl(final OutboundMessage message) {
        final QueueNode node = new QueueNode(message);
        links.linkAfter(links.getLastControl(), node);
        links.setLastControl(node);
        return node;
    }

    QueueNode addAfter(final QueueNode anchor, final OutboundMessage message) {
        final QueueNode node = new QueueNode(message);
        links.linkAfter(anchor, node);
        return node;
    }

    void remove(final QueueNode node) {
        if (node.waitId != LivenessTimers.NO_WAIT) {
            throw new IllegalStateException("확인 대기가 붙은 노드는 거둘 수 없다: " + node.waitId);
        }
        links.unlink(node);
    }

    int size() {
        return links.getNodeCount();
    }

    long bytes() {
        return links.getQueuedBytes();
    }

    boolean isEmpty() {
        return links.getNodeCount() == 0;
    }

    void discard() {
        links = new Links();
    }

    @Nullable
    QueueNode first() {
        return links.getHead();
    }

    void removeForWriting(final QueueNode node) {
        links.forgetControl(node);
        node.waitId = LivenessTimers.NO_WAIT;
        remove(node);
    }
}
