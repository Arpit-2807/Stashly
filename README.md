# Stashly

A Redis-compatible in-memory database built from scratch in Java.
(Compatible means it follows the same message format, called RESP, that Redis clients use.)

> Status: work in progress. Core commands, key expiry and concurrent clients work; persistence, an NIO event loop and a
> dashboard are planned.

## What works today

| Command                                         | What it does                                                               |
|-------------------------------------------------|----------------------------------------------------------------------------|
| `PING [text]`                                   | replies `PONG` (or the text you send)                                      |
| `ECHO text`                                     | replies with the same text                                                 |
| `SET key value [EX seconds \| PX milliseconds]` | saves a value, optionally with a time to live                              |
| `GET key`                                       | reads a value (null if the key is missing or expired)                      |
| `DEL key [key ...]`                             | deletes keys, replies how many were deleted                                |
| `EXISTS key [key ...]`                          | replies how many of the keys exist                                         |
| `INCR key` / `DECR key`                         | adds or subtracts 1 (a missing key starts at 0); the key keeps its expiry  |
| `EXPIRE key seconds`                            | sets a time to live (a negative time deletes the key)                      |
| `TTL key` / `PTTL key`                          | time left in seconds / milliseconds (`-1` = no expiry, `-2` = no such key) |
| `PERSIST key`                                   | removes the expiry                                                         |
| `DBSIZE`                                        | replies how many keys exist                                                |
| `KEYS pattern`                                  | lists keys that match, for example `KEYS *` or `KEYS user*`                |
| `FLUSHALL`                                      | deletes everything                                                         |

Bad input never crashes the server: unknown commands, wrong argument counts, text instead of numbers and numbers that
are too big all get a proper error reply.

## How it works

```
clients -> StashlyServer (port 6380, one thread per client)
              |
              v
          RespParser  ->  CommandHandler  ->  Store  <-  ExpiryCleaner
                                |                         (background thread)
          RespWriter  <---------+
```

- **StashlyServer** accepts connections and starts one thread per client. One failing client never stops the others.
- **RespParser** reads a command from the network stream and turns it into a list like `[SET, name, arpit]`.
- **CommandHandler** checks the arguments and decides what to do for each command. It receives its `Store` through the
  constructor (constructor injection).
- **Store** keeps the data in a `ConcurrentHashMap`. Each value is stored together with its expiry time in one `Entry`,
  so both change in one atomic step.
- **ExpiryCleaner** is a background thread that removes expired keys nobody asks for.
- **RespWriter** builds replies in the RESP format (text, errors, numbers, lists).

## Design notes

- **Two kinds of expiry, like Redis.** Lazy: an expired key is deleted when someone touches it, so a `GET` never returns
  a dead key. Active: a background cleaner checks a small batch of keys with an expiry every 100 ms (at most 200 keys
  and 10 ms per run), so keys nobody reads don't leak memory.
- **Safe deletion.** The cleaner removes an entry only if it is still the same entry it looked at (compare-and-remove),
  so it can never delete a newer value a client just wrote.
- **No lost updates.** Counters use an atomic update, and a test with 20 parallel clients checks that 2,000 increments
  are all counted.
- **Testable time.** The store takes a clock as input, so expiry tests move a fake clock forward instead of sleeping.
- **Careful with numbers from the network.** Expiry and counter arithmetic use exact math, and overflow becomes an error
  reply instead of a crash.

## Run it

Requirements: Java 21 and the included Maven wrapper.

1. Run the tests: `.\mvnw.cmd test`
2. Start the server: run the `StashlyMain` class in IntelliJ. It listens on port 6380.
3. Try it from PowerShell:

```
. .\scripts\stashly-tools.ps1
Stash SET session abc EX 10
Stash TTL session
Stash GET session
Stash INCR visits
Stash KEYS *
```

## Roadmap

- [x] TCP server and RESP parser
- [x] Replies, `PING`, `ECHO`
- [x] `SET`, `GET`, `DEL`, `EXISTS`
- [x] `INCR`, `DECR`, `KEYS`, `DBSIZE`, `FLUSHALL`
- [x] Many clients at once (thread per client)
- [x] Key expiry: `EXPIRE`, `TTL`, `PTTL`, `PERSIST`, `SET ... EX/PX` (lazy and active)
- [ ] Lists (`LPUSH`, `RPUSH`, `LPOP`, `RPOP`, `LRANGE`, `LLEN`)
- [ ] Hashes (`HSET`, `HGET`, `HDEL`, `HGETALL`)
- [ ] Saving data to disk (append-only file)
- [ ] Safety limits (input size, idle timeout, maximum clients, password)
- [ ] Test with the real `redis-cli` and benchmark against real Redis
- [ ] Faster server with a Java NIO event loop
- [ ] Pub/Sub
- [ ] Web dashboard (Spring Boot) and Docker Compose

## Known limits (for now)

- Data is lost when the server stops (persistence is planned).
- One thread per client uses more memory than an event loop (NIO is planned).
- Values are text only.
- `KEYS` looks at every key, so it is slow on very large data.
- Not yet tested with the real `redis-cli`.

## Notes

This is a learning project and is not affiliated with Redis.