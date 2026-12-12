package com.github.tvbox.osc.viewmodel;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class InFlightPlayRetryTest {
    @Test public void newSubscriberAfterBothCancelGetsANewAttempt() throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finishOld = new CountDownLatch(1);
        AtomicInteger cancelledCallbacks = new AtomicInteger();
        AtomicReference<String> retryResult = new AtomicReference<>();
        try {
            InFlightPlayRequests<String, String> requests = new InFlightPlayRequests<>(worker);
            InFlightPlayRequests.Subscription preview = requests.subscribe("A1", () -> {
                started.countDown();
                finishOld.await();
                return "expired";
            }, value -> cancelledCallbacks.incrementAndGet());
            assertTrue(started.await(5, TimeUnit.SECONDS));
            InFlightPlayRequests.Subscription download = requests.subscribe("A1", () -> "duplicate",
                    value -> cancelledCallbacks.incrementAndGet());

            preview.cancel();
            download.cancel();
            requests.subscribe("A1", () -> "fresh", retryResult::set);
            finishOld.countDown();
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);

            assertEquals(0, cancelledCallbacks.get());
            assertEquals("fresh", retryResult.get());
        } finally {
            finishOld.countDown();
            worker.shutdownNow();
        }
    }
}
