package com.safar.auth.service;

/** A problem the user can fix. Must not become a 401: the website would treat that as signed out. */
public class EmailConfirmException extends RuntimeException {
    public EmailConfirmException(String message) {
        super(message);
    }
}
