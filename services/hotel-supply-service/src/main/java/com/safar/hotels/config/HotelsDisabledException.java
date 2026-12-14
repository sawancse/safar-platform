package com.safar.hotels.config;

/** Thrown when the master switch {@code hotels.enabled} is off or no supplier is active. Maps to 503. */
public class HotelsDisabledException extends RuntimeException {
    public HotelsDisabledException(String message) {
        super(message);
    }
}
