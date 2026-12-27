package com.safar.auth.dto;

/** notWorking = our emails to this address have come back since it was last confirmed. */
public record EmailStatusResponse(String email, boolean verified, boolean notWorking) {}
