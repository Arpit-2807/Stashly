package com.arpit.stashly;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class ExpiryCleanerTest {

    @Test
    void theBackgroundThreadRemovesExpiredKeysNobodyAsksFor() throws Exception {
        Store store = new Store(); // real clock
        for(int i =0; i<50; i++) {
            store.setWithExpiry("k" + i, "v", 30); // 30 ms
        }
        store.set("keep", "v");

        ExpiryCleaner cleaner = new ExpiryCleaner(store, 20); //wakes up every 20 ms
        cleaner.start();
        try {
            long deadline = System.currentTimeMillis() + 3_000;
            while(store.size() > 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20); // wait and check, up to 3 seconds
            }
            assertEquals(1, store.size());
            assertEquals("v", store.get("keep"));
        } finally {
            cleaner.stop();
        }
    }
}

