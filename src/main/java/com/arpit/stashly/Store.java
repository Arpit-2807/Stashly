package com.arpit.stashly;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

public class Store {

    private static final long NO_EXPIRY = -1;

    // The value and its expiry time live in ONE object, so one atomic step can change both
    private record Entry(String value, long expireAtMillis) {
        boolean isExpired(long now) {
            return expireAtMillis != NO_EXPIRY && now >= expireAtMillis;
        }
    }

    private final Map<String, Entry> data = new ConcurrentHashMap<>();
    private final LongSupplier clock;     // gives "now" in milliseconds

    public Store() {
        this(System::currentTimeMillis);  // real time
    }

    public Store(LongSupplier clock) {    // tests pass a fake clock here
        this.clock = clock;
    }

    // Returns the entry if it is alive. If it has expired, deletes it and returns null (lazy deletion).
    private Entry live(String key) {
        Entry entry = data.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.isExpired(clock.getAsLong())) {
            data.remove(key, entry);      // remove only if it is still THIS entry (a new SET may have replaced it)
            return null;
        }
        return entry;
    }

    // A plain SET also clears any old expiry, like real Redis
    public void set(String key, String value) {
        data.put(key, new Entry(value, NO_EXPIRY));
    }

    public void setWithExpiry(String key, String value, long ttlMillis) {
        long expireAt = Math.addExact(clock.getAsLong(), ttlMillis);
        data.put(key, new Entry(value, expireAt));
    }

    public String get(String key) {
        Entry entry = live(key);
        return (entry == null) ? null : entry.value();
    }

    public boolean delete(String key) {
        Entry entry = live(key);
        return entry != null && data.remove(key, entry);
    }

    public boolean exists(String key) {
        return live(key) != null;
    }

    // INCR keeps the key's expiry, like real Redis
    public long incrBy(String key, long delta) {
        long now = clock.getAsLong();
        long[] result = new long[1];
        data.compute(key, (k, old) -> {
            boolean missing = (old == null) || old.isExpired(now);
            long current = missing ? 0 : Long.parseLong(old.value());
            result[0] = Math.addExact(current, delta);
            long expireAt = missing ? NO_EXPIRY : old.expireAtMillis();
            return new Entry(String.valueOf(result[0]), expireAt);
        });
        return result[0];
    }

    // Returns true if the key exists. A time in the past deletes the key.
    public boolean expire(String key, long seconds) {
        long now = clock.getAsLong();
        long expireAt = Math.addExact(now, Math.multiplyExact(seconds, 1000L));
        boolean[] changed = new boolean[1];
        data.computeIfPresent(key, (k, old) -> {
            if (old.isExpired(now)) {
                return null;                  // it was already dead: remove it
            }
            changed[0] = true;
            return (expireAt <= now) ? null : new Entry(old.value(), expireAt);
        });
        return changed[0];
    }

    // -2 = no such key, -1 = key has no expiry, otherwise milliseconds left
    public long ttlMillis(String key) {
        Entry entry = live(key);
        if (entry == null) {
            return -2;
        }
        if (entry.expireAtMillis() == NO_EXPIRY) {
            return -1;
        }
        return Math.max(0, entry.expireAtMillis() - clock.getAsLong());
    }

    // Removes the expiry. Returns true if the key had one.
    public boolean persist(String key) {
        long now = clock.getAsLong();
        boolean[] changed = new boolean[1];
        data.computeIfPresent(key, (k, old) -> {
            if (old.isExpired(now)) {
                return null;
            }
            if (old.expireAtMillis() == NO_EXPIRY) {
                return old;
            }
            changed[0] = true;
            return new Entry(old.value(), NO_EXPIRY);
        });
        return changed[0];
    }

    // Counts stored keys. Expired keys that nobody touched are still counted (see the test below).
    public int size() {
        return data.size();
    }

    public void clear() {
        data.clear();
    }

    public List<String> keys(String pattern) {
        Pattern regex = Pattern.compile(globToRegex(pattern));
        long now = clock.getAsLong();
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, Entry> item : data.entrySet()) {
            if (item.getValue().isExpired(now)) {
                data.remove(item.getKey(), item.getValue());   // clean as we pass
                continue;
            }
            if (regex.matcher(item.getKey()).matches()) {
                result.add(item.getKey());
            }
        }
        Collections.sort(result);
        return result;
    }

    private static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (char c : glob.toCharArray()) {
            if (c == '*') {
                sb.append(".*");
            } else if (c == '?') {
                sb.append('.');
            } else {
                sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return sb.toString();
    }
}