package io.github.ppzxc.strand.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class OwnedResourceTest {

    @Test
    void closesTheOwnedResourceWhenOwnershipWasNotTransferred() throws IOException {
        final List<String> closed = new ArrayList<>();
        try (OwnedResource<Closeable> owner = OwnedResource.own(() -> closed.add("resource"))) {
            assertThat(owner.resource()).isNotNull();
        }

        assertThat(closed).containsExactly("resource");
    }

    @Test
    void leavesATransferredResourceOpenForItsNewOwner() throws IOException {
        final List<String> closed = new ArrayList<>();
        try (TrackedResources resources = new TrackedResources()) {
            final Closeable resource = resources.track(() -> closed.add("resource"));
            try (OwnedResource<Closeable> owner = OwnedResource.own(resource)) {
                assertThat(owner.transfer()).isSameAs(resource);
            }
            assertThat(closed).isEmpty();
        }

        assertThat(closed).containsExactly("resource");
    }

    @Test
    void rejectsTransferringOwnershipTwice() throws IOException {
        final List<String> closed = new ArrayList<>();
        try (OwnedResource<Closeable> owner = OwnedResource.own(() -> closed.add("resource"))) {
            owner.transfer();
            assertThatThrownBy(owner::transfer).isInstanceOf(IllegalStateException.class);
        }

        assertThat(closed).isEmpty();
    }

    @Test
    void propagatesCloseFailureWhileOwnershipIsStillHeld() throws IOException {
        final IOException failure = new IOException("close failed");
        try (OwnedResource<Closeable> owner = OwnedResource.own(() -> throwing(failure))) {
            assertThatThrownBy(owner::close).isSameAs(failure);
        }
    }

    private static void throwing(final IOException failure) throws IOException {
        throw failure;
    }
}
