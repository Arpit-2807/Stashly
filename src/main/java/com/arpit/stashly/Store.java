package com.arpit.stashly;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.LinkedHashMap;

public class Store {

    private static final long NO_EXPIRY = -1;


    // The value is an Object: a String (text) or a Deque<String> (a list)
    private record Entry(Object value, long expireAtMillis) {
        boolean isExpired(long now) {
            return expireAtMillis != NO_EXPIRY && now >= expireAtMillis;
        }
    }

    private final Map<String, Entry> data = new ConcurrentHashMap<>();
    private final LongSupplier clock;     // gives "now" in milliseconds
    private final Set<String> expiring = ConcurrentHashMap.newKeySet(); // keys that have (or recently had) an expiry. The cleaner only walks through these.
    private Iterator<String> sweepCursor = Collections.emptyIterator(); // The cleaner's bookmark. Only ONE thread (the cleaner) may call removeExpired.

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

    // one place that turn "some Object" into a list, or throws WRONGTYPE
    @SuppressWarnings("unchecked")
    private static Deque<String> asList(Object value) {
        if(value instanceof Deque<?>) {
            return (Deque<String>) value;
        }
        throw new WrongTypeException();
    }

    //One place that turns "Some Object" into a hash, or throws WRONGTYPE
    @SuppressWarnings("unchecked")
    private static Map<String,String> asHash(Object value) {
        if(value instanceof Map<?,?>) {
            return (Map<String,String>) value;
        }
        throw new WrongTypeException();
    }

    // A plain SET also clears any old expiry, like real Redis
    public void set(String key, String value) {
        data.put(key, new Entry(value, NO_EXPIRY));
    }

    public void setWithExpiry(String key, String value, long ttlMillis) {
        long expireAt = Math.addExact(clock.getAsLong(), ttlMillis);
        data.put(key, new Entry(value, expireAt));
        expiring.add(key);
    }

    public String get(String key) {
        Entry entry = live(key);
        if(entry == null) {
            return null;
        }
        if(entry.value() instanceof String text) {
            return text;
        }
        throw new WrongTypeException();
    }

    public boolean delete(String key) {
        Entry entry = live(key);
        return entry != null && data.remove(key, entry);
    }

    public boolean exists(String key) {
        return live(key) != null;
    }

    // "String", "List", "Hash" or "none"
    public String type(String key) {
        Entry entry = live(key);
        if(entry == null) {
            return "none";
        }
        if(entry.value() instanceof String) {
            return "string";
        }
        if(entry.value() instanceof Deque<?>) {
            return "list";
        }
        return "hash";
    }

    // A list under this key is wrong type
    public long incrBy(String key, long delta) {
        long now = clock.getAsLong();
        long[] result = new long[1];
        data.compute(key, (k, old) -> {
            boolean missing = (old == null) || old.isExpired(now);
            long current = 0;
            if(!missing) {
                if(!(old.value() instanceof String text)) {
                    throw new WrongTypeException();
                }
                current = Long.parseLong(text);
            }
            result[0] = Math.addExact(current, delta);
            long expireAt = missing ? NO_EXPIRY : old. expireAtMillis();
            return new Entry(String.valueOf(result[0]), expireAt);
        });
        return result[0];
    }

    //The list is touched ONLY inside comput / computeIfPresent
    //Add value at head (atHead = true) or tail. Returns the new length.
    public int push(String key, List<String> values, boolean atHead) {
        long now = clock.getAsLong();
        int[] length = new int[1];
        data.compute(key, (k,old) -> {
            boolean missing = (old == null) || old.isExpired(now);
            Deque<String> list = missing ? new ArrayDeque<>() : asList(old.value());
            long expireAt = missing ? NO_EXPIRY : old.expireAtMillis();
            for(String value : values) {
                if(atHead) {
                    list.addFirst(value);
                } else {
                    list.addLast(value);
                }
            }
            length[0] = list.size();
            return new Entry(list, expireAt);
        });
        return length[0];
    }

    //Removes and returns the head (or the tail). Null if there is no List.
    // An empty list is removed, so the kry disappears.
    public String pop(String key, boolean fromHead) {
        long now = clock.getAsLong();
        String[] result = new String[1];
        data.computeIfPresent(key, (k, old) -> {
           if(old.isExpired(now)) {
               return null;
           }
           Deque<String> list = asList(old.value());
           result[0] = fromHead ? list.pollFirst() : list.pollLast();
           return list.isEmpty() ? null : old;
        });
        return result[0];
    }

    public int listLength(String key) {
        long now = clock.getAsLong();
        int[] length = new int[1];
        data.computeIfPresent(key, (k,old) -> {
            if(old.isExpired(now)) {
                return null;
            }
            length[0] = asList(old.value()).size();
            return old;
        });
        return length[0];
    }

    //Items from index start to index stop, both included. Negative numbers count from the end
    public List<String> range(String key, long start, long stop) {
        long now = clock.getAsLong();
        List<String> result = new ArrayList<>();
        data.computeIfPresent(key, (k, old) -> {
            if(old.isExpired(now)) {
                return null;
            }
            Deque<String> list = asList(old.value());
            long size = list.size();
            long from = (start < 0) ? size + start : start;
            long to = (stop < 0) ? size + stop : stop;
            from = Math.max(from, 0);
            to = Math.min(to, size-1);
            long index = 0;
            for(String item : list) {
                if(index > to) {
                    break;
                }
                if(index >= from) {
                    result.add(item);
                }
                index++;
            }
            return old;
        });
        return result;
    }

    // hashes: the field map is touched only inside compute / computeIfPresent
    // fieldAndValues is [field1, value1, field2, value2,....]. Returns how many fields are new.
    public int hset(String key, List<String> fieldsAndValues) {
        long now = clock.getAsLong();
        int[] added = new int[1];
        data.compute(key, (k, old) -> {
            boolean missing = (old == null) || old.isExpired(now);
            Map<String, String> hash = missing ? new LinkedHashMap<>() : asHash(old.value());
            long expireAt = missing ? NO_EXPIRY : old.expireAtMillis();
            for (int i = 0; i < fieldsAndValues.size(); i += 2) {
                String previous = hash.put(fieldsAndValues.get(i), fieldsAndValues.get(i + 1));
                if (previous == null) {
                    added[0]++;
                }
            }
            return new Entry(hash, expireAt);
        });
        return added[0];
    }

    public String hget(String key, String field) {
        long now = clock.getAsLong();
        String[] result = new String[1];
        data.computeIfPresent(key, (k, old) -> {
            if(old.isExpired(now)) {
                return null;
            }
            result[0] = asHash(old.value()).get(field);
            return old;
        });
        return result[0];
    }

    //Removes fields, Returns how many were really removed. An empty hash removes the key.
    public int hdel(String key, List<String> fields) {
        long now = clock.getAsLong();
        int[] removed = new int[1];
        data.computeIfPresent(key, (k, old) -> {
            if(old.isExpired(now)) {
                return null;
            }
            Map<String, String> hash = asHash(old.value());
            for(String field : fields) {
                if(hash.remove(field) != null) {
                    removed[0]++;
                }
            }
            return hash.isEmpty() ? null : old;
        });
        return removed[0];
    }

    public int hashLength(String key) {
        long now = clock.getAsLong();
        int[] length = new int[1];
        data.computeIfPresent(key, (k, old) -> {
            if(old.isExpired(now)) {
                return null;
            }
            length[0] = asHash(old.value()).size();
            return old;
        });
        return length[0];
    }

    // [field1, value1, field2, value2,...] in insertion order
    public List<String> hgetall(String key) {
        long now = clock.getAsLong();
        List<String> result = new ArrayList<>();
        data.computeIfPresent(key, (k, old) -> {
            if(old.isExpired(now)) {
                return null;
            }
            for(Map.Entry<String, String> field : asHash(old.value()).entrySet()) {
                result.add(field.getKey());
                result.add(field.getValue());
            }
            return old;
        });
        return result;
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
        if(changed[0]) {
            expiring.add(key);
        }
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

    // checks at most maxkeys keys that have an expiry and deletes the dead ones.
    // Returns how many keys it deleted.
    public int removeExpired(int maxKeys) {
        long now = clock.getAsLong();
        int checked = 0;
        int removed = 0;
        boolean startedNewLap = false;

        while(checked < maxKeys) {
            if(!sweepCursor.hasNext()) {
                if(startedNewLap) {
                    break; // we already went around once in thid call
                }
                startedNewLap = true;
                sweepCursor = expiring.iterator(); // start a new lap
                continue;
            }
            String key = sweepCursor.next();
            checked++;

            Entry entry = data.get(key);
            if(entry != null && entry.isExpired(now)) {
                if(data.remove(key, entry)) { // compare-and-remove: only THIS entry
                    removed++;
                }
                forgetIfStale(key);
            } else if (entry == null || entry.expireAtMillis() == NO_EXPIRY) {
                forgetIfStale(key); // the key lost is expiry, stop tracking it
            }
        }
        return removed;
    }

    // stop tracking a key, unless someone gave it a new expiry in the meantime.
    private void forgetIfStale(String key) {
        expiring.remove(key);
        Entry again = data.get(key);
        if(again != null && again.expireAtMillis() != NO_EXPIRY) {
            expiring.add(key); // put it back: it has an expiry again
        }
    }
}