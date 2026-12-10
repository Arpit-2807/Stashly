package com.arpit.stashly;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HashTest {

    private static final String WRONG_TYPE =
            "-WRONGTYPE Operation against a key holding the wrong kind of value\r\n";

    private final AtomicLong now = new AtomicLong(1_000);
    private final Store store = new Store(now::get);
    private final CommandHandler handler = new CommandHandler(store);

    private String run(String... parts) {
        return handler.run(List.of(parts));
    }

    private String array(String... items) {
        return RespWriter.array(List.of(items));
    }

    // ---- HSET and HGET ----

    @Test
    void hsetCountsOnlyNewFields() {
        assertEquals(":2\r\n", run("HSET", "user", "name", "arpit", "city", "vadodara"));
        assertEquals(":0\r\n", run("HSET", "user", "name", "arpit2"));     // an update, not a new field
        assertEquals(":1\r\n", run("HSET", "user", "lang", "java"));
    }

    @Test
    void hgetReadsAField() {
        run("HSET", "user", "name", "arpit");
        assertEquals("$5\r\narpit\r\n", run("HGET", "user", "name"));
    }

    @Test
    void hsetOverwritesAnExistingField() {
        run("HSET", "user", "name", "arpit");
        run("HSET", "user", "name", "new");
        assertEquals("$3\r\nnew\r\n", run("HGET", "user", "name"));
        assertEquals(":1\r\n", run("HLEN", "user"));
    }

    @Test
    void hgetOfAMissingFieldOrKeyIsNull() {
        run("HSET", "user", "name", "arpit");
        assertEquals("$-1\r\n", run("HGET", "user", "city"));
        assertEquals("$-1\r\n", run("HGET", "nothing", "name"));
    }

    // ---- HGETALL, HLEN, HEXISTS ----

    @Test
    void hgetallReturnsFieldsAndValuesInOrder() {
        run("HSET", "user", "name", "arpit", "city", "vadodara");
        assertEquals(array("name", "arpit", "city", "vadodara"), run("HGETALL", "user"));
    }

    @Test
    void hgetallOfAMissingKeyIsEmpty() {
        assertEquals("*0\r\n", run("HGETALL", "nothing"));
    }

    @Test
    void hlenAndHexistsWork() {
        run("HSET", "user", "a", "1", "b", "2");
        assertEquals(":2\r\n", run("HLEN", "user"));
        assertEquals(":0\r\n", run("HLEN", "nothing"));
        assertEquals(":1\r\n", run("HEXISTS", "user", "a"));
        assertEquals(":0\r\n", run("HEXISTS", "user", "zzz"));
        assertEquals(":0\r\n", run("HEXISTS", "nothing", "a"));
    }

    // ---- HDEL ----

    @Test
    void hdelReturnsHowManyWereRemoved() {
        run("HSET", "user", "a", "1", "b", "2", "c", "3");
        assertEquals(":2\r\n", run("HDEL", "user", "a", "c", "zzz"));
        assertEquals(":1\r\n", run("HLEN", "user"));
        assertEquals(array("b", "2"), run("HGETALL", "user"));
    }

    @Test
    void removingTheLastFieldRemovesTheKey() {
        run("HSET", "user", "a", "1");
        run("HDEL", "user", "a");
        assertEquals(":0\r\n", run("EXISTS", "user"));
        assertEquals("+none\r\n", run("TYPE", "user"));
    }

    @Test
    void hdelOfAMissingKeyIsZero() {
        assertEquals(":0\r\n", run("HDEL", "nothing", "a"));
    }

    // ---- types ----

    @Test
    void typeIsHash() {
        run("HSET", "user", "a", "1");
        assertEquals("+hash\r\n", run("TYPE", "user"));
    }

    @Test
    void getOnAHashIsWrongType() {
        run("HSET", "user", "a", "1");
        assertEquals(WRONG_TYPE, run("GET", "user"));
        assertEquals(WRONG_TYPE, run("INCR", "user"));
        assertEquals(WRONG_TYPE, run("LPUSH", "user", "x"));
        assertEquals(WRONG_TYPE, run("LLEN", "user"));
    }

    @Test
    void hashCommandsOnATextValueOrAListAreWrongType() {
        run("SET", "text", "v");
        run("RPUSH", "list", "a");
        assertEquals(WRONG_TYPE, run("HSET", "text", "a", "1"));
        assertEquals(WRONG_TYPE, run("HGET", "text", "a"));
        assertEquals(WRONG_TYPE, run("HGETALL", "list"));
        assertEquals(WRONG_TYPE, run("HDEL", "list", "a"));
        assertEquals(WRONG_TYPE, run("HLEN", "list"));
    }

    @Test
    void aWrongTypeErrorChangesNothing() {
        run("SET", "k", "text");
        run("HSET", "k", "a", "1");
        assertEquals("$4\r\ntext\r\n", run("GET", "k"));
    }

    @Test
    void setOverwritesAHash() {
        run("HSET", "k", "a", "1");
        run("SET", "k", "v");
        assertEquals("+string\r\n", run("TYPE", "k"));
    }

    // ---- earlier commands on hashes ----

    @Test
    void delAndExistsWorkOnHashes() {
        run("HSET", "k", "a", "1");
        assertEquals(":1\r\n", run("EXISTS", "k"));
        assertEquals(":1\r\n", run("DEL", "k"));
        assertEquals(":0\r\n", run("EXISTS", "k"));
    }

    @Test
    void hashesCanExpire() {
        run("HSET", "k", "a", "1");
        assertEquals(":1\r\n", run("EXPIRE", "k", "5"));
        now.addAndGet(5_000);
        assertEquals("$-1\r\n", run("HGET", "k", "a"));
        assertEquals(":0\r\n", run("EXISTS", "k"));
    }

    @Test
    void hsetKeepsTheExpiry() {
        run("HSET", "k", "a", "1");
        run("EXPIRE", "k", "10");
        run("HSET", "k", "b", "2");
        assertEquals(":10\r\n", run("TTL", "k"));
    }

    // ---- wrong argument counts ----

    @Test
    void wrongArgumentCountsAreErrors() {
        assertEquals("-ERR wrong number of arguments for 'hset' command\r\n", run("HSET", "k", "f"));
        assertEquals("-ERR wrong number of arguments for 'hset' command\r\n", run("HSET", "k", "f", "v", "g"));
        assertEquals("-ERR wrong number of arguments for 'hget' command\r\n", run("HGET", "k"));
        assertEquals("-ERR wrong number of arguments for 'hdel' command\r\n", run("HDEL", "k"));
    }

    // ---- the concurrency test ----

    @Test
    void parallelHsetsToOneHashLoseNothing() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(20);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < 20; t++) {
            final int worker = t;
            futures.add(pool.submit(() -> {
                for (int i = 0; i < 100; i++) {
                    store.hset("k", List.of("f" + worker + "-" + i, "v"));
                }
            }));
        }
        for (Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();
        assertEquals(2000, store.hashLength("k"));
    }
}