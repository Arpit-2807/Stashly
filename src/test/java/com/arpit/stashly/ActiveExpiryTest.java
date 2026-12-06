package com.arpit.stashly;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class ActiveExpiryTest {

    private final AtomicLong now = new AtomicLong(1_00); // fake lock
    private final Store store = new Store(now::get);

    @Test
    void removesExpiredKeyNobodyTouched() {
        store.setWithExpiry("a", "1", 1_000);
        store.setWithExpiry("b", "2", 1_000);
        store.set("c","3");
        now.addAndGet(1_000);
        assertEquals(2, store.removeExpired(100));
        assertEquals(1, store.size());
    }

    @Test
    void keysNotExpiredYetAreKept() {
        store.setWithExpiry("a", "1", 1_000);
        now.addAndGet(500);
        assertEquals(0, store.removeExpired(100));
        assertEquals(1, store.size());
    }

    @Test
    void workInSmallBatchesCleansEverything() {
        for(int i=0; i<10; i++) {
            store.setWithExpiry("k" + i, "v", 1_000);
        }
        now.addAndGet(1_000);
        assertEquals(4, store.removeExpired(4)); // one bit = at most 4
        for(int i=0; i<10 && store.size() >0; i++) {
            store.removeExpired(4);
        }
        assertEquals(0, store.size());
    }

    @Test
    void everyKeyGetsItsTurnEvenWithTinyBatches() {
        for(int i=0; i<5; i++) {
            store.setWithExpiry("live" + i, "v", 100_000); // loves a long time
            store.setWithExpiry("dead" + i, "v", 1_000); // dies soon
        }
        now.addAndGet(1_000);
        for(int i=0; i<20; i++) {
            store.removeExpired(3);
        }
        assertEquals(5, store.size());
        for(int i=0; i<5; i++) {
            assertEquals("v", store.get("live" + i));
        }
    }

    @Test
    void aPersistedKeyIsNotDeleted() {
        store.setWithExpiry("k", "v", 1_000);
        store.persist("k");
        now.addAndGet(5_000);
        assertEquals(0, store.removeExpired(100));
        assertEquals("v", store.get("k"));
    }

    @Test
    void aNewValueWrittenAfterExpiryIsNotDeleted() {
        store.setWithExpiry("k","old",1_000);
        now.addAndGet(1_000);
        store.set("k","new"); // a client rewrote it just in time
        assertEquals(0, store.removeExpired(100));
        assertEquals("new", store.get("k"));
    }

    @Test
    void aKeyGivenANewExpiryIsStillCleanedLater() {
        store.setWithExpiry("k", "v", 1_000);
        store.persist("k");
        store.removeExpired(100); // the cleaner stops tracking it
        store.expire("k",1); // now it expires again
        now.addAndGet(1_000);
        assertEquals(1, store.removeExpired(100));
    }
}

