package com.safar.user.verification;

/**
 * What a provider said about one check.
 *
 * @param outcome      VALID (record found and fine), INVALID (definite "no"), UNAVAILABLE (couldn't check)
 * @param nameOnRecord name held by the issuer (PAN/Aadhaar/bank/GST/licence), null if not returned
 * @param reference    the vendor's request id, kept for support and audits
 * @param message      short reason, safe to show to the person being checked
 * @param score        face-match similarity 0..1, null for other checks
 * @param validTill    licence expiry (ISO date) when known, else null
 */
public record CheckResult(Outcome outcome, String nameOnRecord, String reference, String message,
                          Double score, String validTill) {

    public enum Outcome { VALID, INVALID, UNAVAILABLE }

    public static CheckResult valid(String nameOnRecord, String reference) {
        return new CheckResult(Outcome.VALID, nameOnRecord, reference, null, null, null);
    }

    public static CheckResult invalid(String message, String reference) {
        return new CheckResult(Outcome.INVALID, null, reference, message, null, null);
    }

    public static CheckResult unavailable(String message) {
        return new CheckResult(Outcome.UNAVAILABLE, null, null, message, null, null);
    }

    public boolean isValid() { return outcome == Outcome.VALID; }
    public boolean isInvalid() { return outcome == Outcome.INVALID; }
}
