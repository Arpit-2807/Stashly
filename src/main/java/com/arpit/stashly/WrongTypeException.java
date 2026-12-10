package com.arpit.stashly;

//Thrown when a command meets the wrong kind of value (for example GET on a list)
public class WrongTypeException extends RuntimeException {

    public WrongTypeException() {

        //last two flags: no suppressed list, and NO stack trace (cheap to create)
        super("wrong type", null, false, false
        );
    }
}
