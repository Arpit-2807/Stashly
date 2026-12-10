package com.arpit.stashly;

import java.util.List;


public class CommandHandler {

    private final Store store;

    //Constructor injection
    public CommandHandler(Store store) {
        this.store = store;
    }

    public String run(List<String> command) {
        try {
            return execute(command);
        } catch (WrongTypeException e) {
            return RespWriter.wrongType();
        }
    }

    private String execute(List<String> command) {
        if(command.isEmpty()) {
            return RespWriter.error("empty command");
        }

        String name = command.get(0).toUpperCase();

        switch(name) {
            case "PING":
                if(command.size() == 1) {
                    return RespWriter.simple("PONG");
                }
                return RespWriter.bulk(command.get(1));

            case "ECHO":
                if(command.size() != 2) {
                    return RespWriter.error("wrong number of arguments for 'echo' command");
                }
                return RespWriter.bulk(command.get(1));

            case "SET": {
                return set(command);
            }


            case "GET": {
                if(command.size() != 2) {
                    return wrongArgs("get");
                }
                return RespWriter.bulk(store.get(command.get(1))); // null -> $-1
            }

            case "DEL": {
                if(command.size() < 2) {
                    return wrongArgs("del");
                }
                int deleted=0;
                for(int i=1; i<command.size(); i++){
                    if(store.delete(command.get(i))) {
                        deleted++;
                    }
                }
                return RespWriter.integer(deleted);
            }

            case "EXISTS": {
                if(command.size() < 2) {
                    return wrongArgs("exists");
                }
                int found = 0;
                for(int i = 1; i < command.size(); i++) {
                    if(store.exists(command.get(i))) {
                        found++;
                    }
                }
                return RespWriter.integer(found);
            }

            case "INCR":
                if(command.size() !=2){
                    return wrongArgs("incr");
                }
                return changeNumber(command.get(1), 1);

            case "DECR":
                if(command.size() != 2) {
                    return wrongArgs("decr");
                }
                return changeNumber(command.get(1), -1);

            case "DBSIZE":
                if(command.size() != 1) {
                    return wrongArgs("dbsize");
                }
                return RespWriter.integer(store.size());

            case "KEYS":
                if(command.size() != 2) {
                    return wrongArgs("keys");
                }
                return RespWriter.array(store.keys(command.get(1)));

            case "FLUSHALL":
                store.clear();
                return RespWriter.simple("OK");

            case "EXPIRE":
                if (command.size() !=3){
                    return wrongArgs("expire");
                }
                return expire(command.get(1), command.get(2));

            case "TTL": {
                if(command.size() != 2) {
                    return wrongArgs("ttl");
                }
                long millis = store.ttlMillis(command.get(1));
                // negative numbers (-1, -2) are codes, so we keep them as they are
                return RespWriter.integer(millis < 0 ? millis : (millis + 500) / 1000);
            }

            case "PTTL":
                if (command.size() != 2) {
                    return wrongArgs("pttl");
                }
                return RespWriter.integer(store.ttlMillis(command.get(1)));

            case "PERSIST":
                if(command.size() != 2) {
                    return wrongArgs("persist");
                }
                return RespWriter.integer(store.persist(command.get(1)) ? 1 : 0);

            case "LPUSH":
                return push(command, true, "lpush");

            case "RPUSH":
                return push(command, false, "rpush");

            case "LPOP": {
                if (command.size() != 2) {
                    return wrongArgs("lpop");
                }
                return RespWriter.bulk(store.pop(command.get(1), true));
            }

            case "RPOP": {
                if (command.size() != 2) {
                    return wrongArgs("rpop");
                }
                return RespWriter.bulk(store.pop(command.get(1), false));
            }

            case "LLEN":
                if(command.size() != 2) {
                    return wrongArgs("llen");
                }
                return RespWriter.integer(store.listLength(command.get(1)));

            case "LRANGE":{
                if(command.size() != 4) {
                    return wrongArgs("lrange");
                }
                try {
                    long start = Long.parseLong(command.get(2));
                    long stop = Long.parseLong(command.get(3));
                    return RespWriter.array(store.range(command.get(1), start, stop));
                } catch (NumberFormatException e) {
                    return RespWriter.error("value is not an integer or out of range");
                }
            }

            case "TYPE":
                if(command.size() != 2) {
                    return wrongArgs("type");
                }
                return RespWriter.simple(store.type(command.get(1)));

            case "HSET": {
                if(command.size() < 4 || command.size() % 2 !=0) {
                    return wrongArgs("hset");
                }
                int added = store.hset(command.get(1), command.subList(2, command.size()));
                return RespWriter.integer(added);
            }

            case "HGET":
                if(command.size() != 3) {
                    return wrongArgs("hget");
                }
                return RespWriter.bulk(store.hget(command.get(1), command.get(2)));

            case "HDEL":
                if (command.size() < 3) {
                    return wrongArgs("hdel");
                }
                return RespWriter.integer(store.hdel(command.get(1), command.subList(2, command.size())));

            case "HGETALL":
                if(command.size() != 2) {
                    return wrongArgs("hgetall");
                }
                return RespWriter.array(store.hgetall(command.get(1)));

            case "HLEN":
                if(command.size() != 2) {
                    return wrongArgs("hlen");
                }
                return RespWriter.integer(store.hashLength(command.get(1)));

            case "HEXISTS":
                if(command.size() != 3) {
                    return wrongArgs("hexists");
                }
                return RespWriter.integer(store.hget(command.get(1), command.get(2)) != null ? 1 : 0);

            default:
                return RespWriter.error("unknown command '" + name + "'");
        }
    }

    private String wrongArgs(String commandName) {
        return RespWriter.error("wrong number of arguments for '" + commandName + "' command");
    }

    private String push(List<String> command, boolean atHead, String name) {
        if(command.size() < 3) {
            return wrongArgs(name);
        }
        int length = store.push(command.get(1), command.subList(2, command.size()), atHead);
        return RespWriter.integer(length);
    }

    //SET key value [EX seconds | PX milliseconds]
    private String set(List<String> command) {
        if(command.size() !=3 && command.size() !=5) {
            return wrongArgs("set");
        }
        String key = command.get(1);
        String value = command.get(2);
        if(command.size() == 3) {
            store.set(key, value);
            return RespWriter.simple("OK");
        }

        long amount;
        try {
            amount = Long.parseLong(command.get(4));
        } catch (NumberFormatException e) {
            return RespWriter.error("value is not an integer or out of range");
        }
        if(amount <= 0) {
            return RespWriter.error("invalid expire time in 'set' command");
        }

        try {
            long ttlMillis;
            switch (command.get(3).toUpperCase()) {
                case "EX":
                    ttlMillis = Math.multiplyExact(amount, 1000L);
                    break;

                case "PX":
                    ttlMillis = amount;
                    break;

                default:
                    return RespWriter.error("syntax error");
            }
            store.setWithExpiry(key, value, ttlMillis);
            return RespWriter.simple("OK");
        } catch (ArithmeticException e) {
            return RespWriter.error("invalid expire time in 'set' command");
        }
    }

    private String expire(String key, String secondsText){
        try {
            long seconds = Long.parseLong(secondsText);
            return RespWriter.integer(store.expire(key, seconds) ? 1 : 0);
        } catch (NumberFormatException e) {
            return RespWriter.error("value is not an integer or out of range");
        } catch (ArithmeticException e) {
            return RespWriter.error("invalid expire time in 'expire' command");
        }
    }

    private String changeNumber(String key, long delta) {
        try {
            return RespWriter.integer(store.incrBy(key, delta));
        } catch (NumberFormatException | ArithmeticException e) {
            return RespWriter.error("value is not an integer or out of range");
        }
    }
}
