package com.arpit.stashly;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class ExpiryCleaner {

    private static final int BATCH = 200; // keys per bite
    private static final long TIME_BUDGET_NANOS = 10_000_000L; // 10ms per tick

    private final Store store;
    private final long periodMillis;
    private final ScheduledExecutorService scheduler;

    public ExpiryCleaner(Store store, long periodMillis) {
        this.store = store;
        this.periodMillis = periodMillis;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "expiry-cleaner");
            thread.setDaemon(true); // never blocks program shutdown
            return thread;
        });
    }

    public void start() {
        scheduler.scheduleWithFixedDelay(this::tick, periodMillis, periodMillis, TimeUnit.MILLISECONDS);
    }

    public void stop() {
        scheduler.shutdownNow();
    }

    private void tick() {
        try {
            long deadline = System.nanoTime() + TIME_BUDGET_NANOS;
            int removed;
            do {
                removed = store.removeExpired(BATCH);
            } while (removed * 4 > BATCH && System.nanoTime() < deadline); // more than 25% were dead: go again
        } catch(RuntimeException e) {
            // without this, one exception would stop the cleaner forever, silently
            System.out.println("Expiry cleaner problem: " + e);
        }
    }

}
