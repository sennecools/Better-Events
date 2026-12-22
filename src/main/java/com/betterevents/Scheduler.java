package com.betterevents;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** Decides when the next automatic event is due, counted from the previous start, and which type it is. */
final class Scheduler {
    static final long RETRY_MILLIS = TimeUnit.MINUTES.toMillis(1);

    private final RandomGenerator random;
    private long lastStart;
    private long retryAt;
    private EventType previous;

    Scheduler(RandomGenerator random, long now) {
        this.random = random;
        this.lastStart = now;
        this.retryAt = now;
    }

    long nextStart(int intervalMinutes) {
        return Math.max(lastStart + TimeUnit.MINUTES.toMillis(intervalMinutes), retryAt);
    }

    void postpone(long now) {
        retryAt = now + RETRY_MILLIS;
    }

    void started(EventType type, long now) {
        previous = type;
        lastStart = now;
        retryAt = now;
    }

    Optional<EventType> pick(String profile, Predicate<EventType> available) {
        List<EventType> playable = Arrays.stream(EventType.values())
                .filter(type -> type.allowed(profile))
                .filter(available)
                .toList();
        List<EventType> fresh = playable.stream().filter(type -> type != previous).toList();
        List<EventType> pool = fresh.isEmpty() ? playable : fresh;
        return pool.isEmpty() ? Optional.empty() : Optional.of(pool.get(random.nextInt(pool.size())));
    }
}
