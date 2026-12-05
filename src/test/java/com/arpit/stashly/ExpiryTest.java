package com.arpit.stashly;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ExpiryTest {

    private final AtomicLong now = new AtomicLong(1_000);          // our fake clock
    private final Store store = new Store(now::get);
    private final CommandHandler handler = new CommandHandler(store);

    // ---- Store level ----

    @Test
    void keyIsAliveBeforeItsTimeAndGoneAfter() {
        store.setWithExpiry("k", "v", 10_000);
        now.addAndGet(9_999);
        assertEquals("v", store.get("k"));
        now.addAndGet(1);
        assertEquals(null, store.get("k"));
    }

    @Test
    void sizeStillCountsAnExpiredKeyUntilSomeoneTouchesIt() {
        store.setWithExpiry("k", "v", 1_000);
        now.addAndGet(1_000);
        assertEquals(1, store.size());     // the weakness of lazy deletion: it is still in memory
        store.get("k");                    // touching it deletes it
        assertEquals(0, store.size());
    }

    @Test
    void keysSkipsAndCleansExpiredKeys() {
        store.set("a", "1");
        store.setWithExpiry("b", "2", 1_000);
        now.addAndGet(1_000);
        assertEquals(List.of("a"), store.keys("*"));
        assertEquals(1, store.size());
    }

    @Test
    void deleteOfAnExpiredKeyReturnsFalse() {
        store.setWithExpiry("k", "v", 1_000);
        now.addAndGet(1_000);
        assertFalse(store.delete("k"));
    }

    // ---- Command level ----

    @Test
    void setWithExAddsATtl() {
        assertEquals("+OK\r\n", handler.run(List.of("SET", "k", "v", "EX", "10")));
        assertEquals(":10\r\n", handler.run(List.of("TTL", "k")));
    }

    @Test
    void keyDisappearsAfterItsTtl() {
        handler.run(List.of("SET", "k", "v", "EX", "10"));
        now.addAndGet(10_000);
        assertEquals("$-1\r\n", handler.run(List.of("GET", "k")));
    }

    @Test
    void pxUsesMilliseconds() {
        handler.run(List.of("SET", "k", "v", "PX", "1500"));
        assertEquals(":1500\r\n", handler.run(List.of("PTTL", "k")));
        now.addAndGet(1_500);
        assertEquals(":-2\r\n", handler.run(List.of("PTTL", "k")));
    }

    @Test
    void ttlOfMissingKeyIsMinusTwo() {
        assertEquals(":-2\r\n", handler.run(List.of("TTL", "nothing")));
    }

    @Test
    void ttlOfKeyWithoutExpiryIsMinusOne() {
        handler.run(List.of("SET", "k", "v"));
        assertEquals(":-1\r\n", handler.run(List.of("TTL", "k")));
    }

    @Test
    void expireSetsATtl() {
        handler.run(List.of("SET", "k", "v"));
        assertEquals(":1\r\n", handler.run(List.of("EXPIRE", "k", "5")));
        assertEquals(":5\r\n", handler.run(List.of("TTL", "k")));
    }

    @Test
    void expireOnAMissingKeyReturnsZero() {
        assertEquals(":0\r\n", handler.run(List.of("EXPIRE", "nothing", "5")));
    }

    @Test
    void negativeExpireDeletesTheKey() {
        handler.run(List.of("SET", "k", "v"));
        assertEquals(":1\r\n", handler.run(List.of("EXPIRE", "k", "-1")));
        assertEquals("$-1\r\n", handler.run(List.of("GET", "k")));
    }

    @Test
    void persistRemovesTheTtl() {
        handler.run(List.of("SET", "k", "v", "EX", "10"));
        assertEquals(":1\r\n", handler.run(List.of("PERSIST", "k")));
        assertEquals(":-1\r\n", handler.run(List.of("TTL", "k")));
    }

    @Test
    void aPlainSetClearsTheTtl() {
        handler.run(List.of("SET", "k", "v", "EX", "10"));
        handler.run(List.of("SET", "k", "new"));
        assertEquals(":-1\r\n", handler.run(List.of("TTL", "k")));
    }

    @Test
    void incrKeepsTheTtl() {
        handler.run(List.of("SET", "n", "5", "EX", "10"));
        assertEquals(":6\r\n", handler.run(List.of("INCR", "n")));
        assertEquals(":10\r\n", handler.run(List.of("TTL", "n")));
    }

    // ---- Bad input must give errors, never crashes ----

    @Test
    void zeroExpireTimeIsAnError() {
        assertEquals("-ERR invalid expire time in 'set' command\r\n",
                handler.run(List.of("SET", "k", "v", "EX", "0")));
    }

    @Test
    void textExpireTimeIsAnError() {
        assertEquals("-ERR value is not an integer or out of range\r\n",
                handler.run(List.of("SET", "k", "v", "EX", "abc")));
    }

    @Test
    void unknownSetOptionIsASyntaxError() {
        assertEquals("-ERR syntax error\r\n",
                handler.run(List.of("SET", "k", "v", "ZZ", "5")));
    }

    @Test
    void hugeExpireTimeIsAnErrorNotACrash() {
        handler.run(List.of("SET", "k", "v"));
        assertEquals("-ERR invalid expire time in 'expire' command\r\n",
                handler.run(List.of("EXPIRE", "k", "9223372036854775807")));
    }
}