package io.nl2sql.core;

/** A connection was asked for by a name that is not configured under {@code nl2sql.connections}. */
public class UnknownConnectionException extends Nl2SqlException {
    public UnknownConnectionException(String message) {
        super(message);
    }
}
