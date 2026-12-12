package com.github.tvbox.osc.viewmodel;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;

public class InFlightPlayRequestsTest {
    private final Queue<Runnable> queue = new ArrayDeque<>();
    private final InFlightPlayRequests<String, String> requests = new InFlightPlayRequests<>(queue::add);
    private final AtomicInteger calls = new AtomicInteger();

    @Test public void downloadJoiningRunningPreviewSurvivesPreviewCancellation() {
        List<String> preview = new ArrayList<>();
        List<String> download = new ArrayList<>();
        InFlightPlayRequests.Subscription[] playback = new InFlightPlayRequests.Subscription[1];
        playback[0] = requests.subscribe("episode-one", () -> {
            calls.incrementAndGet();
            requests.subscribe("episode-one", this::unexpectedDuplicate, download::add);
            playback[0].cancel();
            return "one";
        }, preview::add);
        requests.subscribe("episode-two", () -> "two", preview::add);

        queue.remove().run();
        queue.remove().run();
        assertEquals(1, calls.get());
        assertEquals(Collections.singletonList("one"), download);
        assertEquals(Collections.singletonList("two"), preview);
    }

    @Test public void cancellingDownloadLeavesPreviewSubscribed() {
        List<String> preview = new ArrayList<>();
        List<String> download = new ArrayList<>();
        requests.subscribe("episode", () -> "media", preview::add);
        requests.subscribe("episode", this::unexpectedDuplicate, download::add).cancel();

        assertEquals(1, queue.size());
        queue.remove().run();
        assertEquals(Collections.singletonList("media"), preview);
        assertEquals(Collections.emptyList(), download);
    }

    @Test public void skipsAbandonedQueuedRequestsAndAllowsFreshSubscription() {
        List<String> results = new ArrayList<>();
        requests.subscribe("episode", this::unexpectedDuplicate, results::add).cancel();
        requests.subscribe("episode", () -> "fresh", results::add);

        queue.remove().run();
        queue.remove().run();
        assertEquals(Collections.singletonList("fresh"), results);
    }

    @Test public void abandonedCompletionKeepsReplacementAvailableToLaterSubscribers() {
        List<String> cancelled = new ArrayList<>();
        List<String> retry = new ArrayList<>();
        List<String> later = new ArrayList<>();
        AtomicReference<InFlightPlayRequests.Subscription> original = new AtomicReference<>();
        original.set(requests.subscribe("episode", () -> {
            original.get().cancel();
            requests.subscribe("episode", () -> "fresh", retry::add);
            return "expired";
        }, cancelled::add));

        queue.remove().run();
        requests.subscribe("episode", this::unexpectedDuplicate, later::add);

        assertEquals(1, queue.size());
        queue.remove().run();
        assertEquals(Collections.emptyList(), cancelled);
        assertEquals(Collections.singletonList("fresh"), retry);
        assertEquals(Collections.singletonList("fresh"), later);
    }

    private String unexpectedDuplicate() {
        throw new AssertionError("Spider should not resolve a duplicate or abandoned request");
    }
}
