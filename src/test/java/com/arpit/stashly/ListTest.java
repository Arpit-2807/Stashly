package com.arpit.stashly;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ListTest {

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

    //pushing and reading

    @Test
    void lpushPutsTheNewestItemFirst() {
        assertEquals(":3\r\n", run("LPUSH", "k", "a", "b", "c"));
        assertEquals(array("c", "b", "a"), run("LRANGE", "k", "0", "-1"));
    }

    @Test
    void rpushKeepsTheOrder() {
        assertEquals(":3\r\n", run("RPUSH", "k", "a", "b", "c"));
        assertEquals(array("a", "b", "c"), run("LRANGE", "k", "0", "-1"));
    }

    @Test
    void pushesFromBothEndsCanBeMixed() {
        run("RPUSH", "k", "b");
        run("LPUSH", "k", "a");
        run("RPUSH", "k", "c");
        assertEquals(array("a", "b", "c"), run("LRANGE", "k", "0", "-1"));
        assertEquals(":3\r\n", run("LLEN", "k"));
    }

    @Test
    void llenOfAMissingKeyIsZero() {
        assertEquals(":0\r\n", run("LLEN", "nothing"));
    }

    //popping

    @Test
    void lpopTakesFromTheFrontAndRpopFromTheBack() {
        run("RPUSH", "k", "a", "b", "c");
        assertEquals("$1\r\na\r\n", run("LPOP", "k"));
        assertEquals("$1\r\nc\r\n", run("RPOP", "k"));
        assertEquals(":1\r\n", run("LLEN", "k"));
    }

    @Test
    void popFromAMissingKeyIsNull() {
        assertEquals("$-1\r\n", run("LPOP", "nothing"));
        assertEquals("$-1\r\n", run("RPOP", "nothing"));
    }

    @Test
    void anEmptyListDisappears() {
        run("RPUSH", "k", "a");
        run("LPOP", "k");
        assertEquals(":0\r\n", run("EXISTS", "k"));
        assertEquals("+none\r\n", run("TYPE", "k"));
    }

    // ---- LRANGE ----

    @Test
    void lrangeAcceptsNegativeIndexes() {
        run("RPUSH", "k", "a", "b", "c", "d", "e");
        assertEquals(array("d", "e"), run("LRANGE", "k", "-2", "-1"));
        assertEquals(array("b", "c", "d"), run("LRANGE", "k", "1", "-2"));
    }

    @Test
    void lrangeStopsAtTheEndOfTheList() {
        run("RPUSH", "k", "a", "b", "c", "d", "e");
        assertEquals(array("d", "e"), run("LRANGE", "k", "3", "100"));
    }

    @Test
    void lrangeWithStartAfterStopIsEmpty() {
        run("RPUSH", "k", "a", "b", "c", "d", "e");
        assertEquals("*0\r\n", run("LRANGE", "k", "3", "1"));
    }

    @Test
    void lrangeOfAMissingKeyIsEmpty() {
        assertEquals("*0\r\n", run("LRANGE", "nothing", "0", "-1"));
    }

    @Test
    void lrangeWithHugeNumbersDoesNotCrash() {
        run("RPUSH", "k", "a", "b", "c");
        assertEquals(array("a", "b", "c"),
                run("LRANGE", "k", "-9223372036854775808", "9223372036854775807"));
        assertEquals("*0\r\n", run("LRANGE", "k", "9223372036854775807", "9223372036854775807"));
    }

    @Test
    void lrangeWithTextIsAnError() {
        assertEquals("-ERR value is not an integer or out of range\r\n",
                run("LRANGE", "k", "a", "b"));
    }

    //wrong types

    @Test
    void getOnAListIsWrongType() {
        run("RPUSH", "k", "a");
        assertEquals(WRONG_TYPE, run("GET", "k"));
    }

    @Test
    void lpushOnATextValueIsWrongType() {
        run("SET", "k", "text");
        assertEquals(WRONG_TYPE, run("LPUSH", "k", "a"));
        assertEquals(WRONG_TYPE, run("LLEN", "k"));
        assertEquals(WRONG_TYPE, run("LRANGE", "k", "0", "-1"));
        assertEquals(WRONG_TYPE, run("LPOP", "k"));
    }

    @Test
    void incrOnAListIsWrongType() {
        run("RPUSH", "k", "a");
        assertEquals(WRONG_TYPE, run("INCR", "k"));
    }

    @Test
    void aWrongTypeErrorChangesNothing() {
        run("SET", "k", "text");
        run("LPUSH", "k", "a");
        assertEquals("$4\r\ntext\r\n", run("GET", "k"));
    }

    @Test
    void setOverwritesAList() {
        run("RPUSH", "k", "a");
        run("SET", "k", "v");
        assertEquals("$1\r\nv\r\n", run("GET", "k"));
        assertEquals("+string\r\n", run("TYPE", "k"));
    }

    @Test
    void typeShowsTheKindOfValue() {
        run("SET", "s", "v");
        run("RPUSH", "l", "a");
        assertEquals("+string\r\n", run("TYPE", "s"));
        assertEquals("+list\r\n", run("TYPE", "l"));
        assertEquals("+none\r\n", run("TYPE", "nothing"));
    }

    //lists and the commands from earlier days

    @Test
    void delAndExistsWorkOnLists() {
        run("RPUSH", "k", "a");
        assertEquals(":1\r\n", run("EXISTS", "k"));
        assertEquals(":1\r\n", run("DEL", "k"));
        assertEquals(":0\r\n", run("EXISTS", "k"));
    }

    @Test
    void listsCanExpire() {
        run("RPUSH", "k", "a");
        assertEquals(":1\r\n", run("EXPIRE", "k", "5"));
        assertEquals(":5\r\n", run("TTL", "k"));
        now.addAndGet(5_000);
        assertEquals(":0\r\n", run("LLEN", "k"));
        assertEquals(":0\r\n", run("EXISTS", "k"));
    }

    @Test
    void pushingKeepsTheExpiry() {
        run("RPUSH", "k", "a");
        run("EXPIRE", "k", "10");
        run("RPUSH", "k", "b");
        assertEquals(":10\r\n", run("TTL", "k"));
    }

    @Test
    void pushingOnAnExpiredKeyStartsAFreshList() {
        run("RPUSH", "k", "a");
        run("EXPIRE", "k", "1");
        now.addAndGet(1_000);
        assertEquals(":1\r\n", run("RPUSH", "k", "b"));
        assertEquals(":-1\r\n", run("TTL", "k"));
        assertEquals(array("b"), run("LRANGE", "k", "0", "-1"));
    }

    //wrong number of arguments

    @Test
    void wrongArgumentCountsAreErrors() {
        assertEquals("-ERR wrong number of arguments for 'lpush' command\r\n", run("LPUSH", "k"));
        assertEquals("-ERR wrong number of arguments for 'lpop' command\r\n", run("LPOP"));
        assertEquals("-ERR wrong number of arguments for 'lrange' command\r\n", run("LRANGE", "k", "0"));
    }

    //the important concurrency test

    @Test
    void parallelPushesToOneListLoseNothing() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(20);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < 20; t++) {
            futures.add(pool.submit(() -> {
                for (int i = 0; i < 100; i++) {
                    store.push("k", List.of("x"), true);
                }
            }));
        }
        for (Future<?> future : futures) {
            future.get();
        }
        pool.shutdown();
        assertEquals(2000, store.listLength("k"));
    }
}