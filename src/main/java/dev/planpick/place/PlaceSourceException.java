package dev.planpick.place;

public class PlaceSourceException extends RuntimeException {
    public PlaceSourceException(String message) {
        super(message);
    }

    public PlaceSourceException(String message, Throwable cause) {
        super(message, cause);
    }
}
