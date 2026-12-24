package com.safar.booking.service;

import com.safar.booking.entity.Booking;
import com.safar.booking.entity.enums.BookingStatus;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.function.Supplier;

/**
 * Who may cancel a stay, and how much of an online payment goes back.
 * <ul>
 *   <li>Once the check-in time has come (or the guest checked in, or didn't show up) guests and
 *       hosts can't cancel, and nothing is refunded automatically. An admin still can cancel.</li>
 *   <li>Cancelled before that by the host or an admin: everything back.</li>
 *   <li>Cancelled before that by the guest: by the policy shown when they booked.</li>
 * </ul>
 */
public final class StayCancellation {

    public enum By { GUEST, HOST, ADMIN }

    /** {@code percent} of what was paid; null = no automatic refund. A paid security deposit is on top. */
    public record Refund(Integer percent, String rule) {}

    static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private StayCancellation() {}

    public static LocalDateTime nowIst() { return LocalDateTime.now(IST); }

    /** True from the check-in time on, or earlier if the guest is already in. */
    public static boolean stayBegan(Booking b, LocalDateTime now) {
        if (b.getStatus() == BookingStatus.PENDING_PAYMENT) return false;   // never confirmed: there is no stay
        return b.getStatus() != BookingStatus.CONFIRMED || !now.isBefore(b.getCheckIn());
    }

    /** Throws when a guest or host may not cancel anymore. */
    public static void requireCancellable(Booking b, LocalDateTime now) {
        if (b.getStatus() == BookingStatus.CANCELLED || b.getStatus() == BookingStatus.COMPLETED) {
            throw new IllegalStateException("Booking cannot be cancelled in status: " + b.getStatus());
        }
        if (stayBegan(b, now)) {
            throw new IllegalStateException("This stay can't be cancelled anymore because the check-in time has passed. "
                    + "Please contact BhramanKaro support if something is wrong");
        }
    }

    /** @param policy the listing's policy, only asked for when it decides the refund */
    public static Refund refund(Booking b, By by, LocalDateTime now, Supplier<String> policy) {
        if (stayBegan(b, now)) return new Refund(null, "The stay had begun: no automatic refund");
        if (b.getStatus() == BookingStatus.PENDING_PAYMENT) return new Refund(100, "Cancelled before the booking was confirmed");
        if (by != By.GUEST) return new Refund(100, by == By.HOST ? "Cancelled by the host" : "Cancelled by BhramanKaro");
        if (Boolean.TRUE.equals(b.getNonRefundable())) return new Refund(0, "Booked at the non-refundable price");

        String p = policy.get();
        if (p == null || p.isBlank()) {
            throw new IllegalStateException("We couldn't check the cancellation policy right now, please try again");
        }
        Duration left = Duration.between(now, b.getCheckIn());
        boolean over48 = left.compareTo(Duration.ofHours(48)) > 0;
        boolean over24 = left.compareTo(Duration.ofHours(24)) >= 0;
        String when = over48 ? "more than 48 hours before check-in" : over24 ? "24 to 48 hours before check-in" : "less than 24 hours before check-in";
        int percent = switch (p.trim().toUpperCase()) {
            case "FREE" -> over48 ? 100 : 50;
            case "MODERATE" -> over48 ? 100 : over24 ? 50 : 0;
            case "STRICT" -> over48 ? 50 : 0;
            default -> throw new IllegalStateException("Unknown cancellation policy " + p);
        };
        return new Refund(percent, p.trim().toUpperCase() + " policy, " + when);
    }
}
