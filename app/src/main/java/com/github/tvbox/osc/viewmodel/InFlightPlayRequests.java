package com.github.tvbox.osc.viewmodel;

import androidx.core.util.Consumer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;

/** Shares one queued or running resolution among subscribers with independent cancellation. */
final class InFlightPlayRequests<K, V> {
    interface Subscription {
        void cancel();
    }

    private final Executor executor;
    private final Map<K, Pending> requests = new HashMap<>();

    InFlightPlayRequests(Executor executor) {
        this.executor = executor;
    }

    synchronized Subscription subscribe(K key, Callable<V> resolve, Consumer<V> callback) {
        Pending existing = requests.get(key);
        Pending request = existing == null ? new Pending() : existing;
        Listener listener = new Listener(callback);
        request.listeners.add(listener);
        if (existing == null) {
            requests.put(key, request);
            executor.execute(() -> run(key, request, resolve));
        }
        return () -> {
            synchronized (InFlightPlayRequests.this) {
                listener.cancelled = true;
                request.listeners.remove(listener);
                if (request.listeners.isEmpty() && requests.get(key) == request) {
                    requests.remove(key);
                }
            }
        };
    }

    private void run(K key, Pending request, Callable<V> resolve) {
        synchronized (this) {
            if (requests.get(key) != request) return;
        }

        V result = null;
        List<Listener> listeners;
        try {
            result = resolve.call();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // The caller delivers an empty result through its usual failure path.
        } finally {
            synchronized (this) {
                if (requests.get(key) == request) requests.remove(key);
                listeners = new ArrayList<>(request.listeners);
                request.listeners.clear();
            }
        }
        for (Listener listener : listeners) {
            if (!listener.cancelled) listener.callback.accept(result);
        }
    }

    private final class Pending {
        final List<Listener> listeners = new ArrayList<>();
    }

    private final class Listener {
        final Consumer<V> callback;
        volatile boolean cancelled;

        Listener(Consumer<V> callback) {
            this.callback = callback;
        }
    }
}
