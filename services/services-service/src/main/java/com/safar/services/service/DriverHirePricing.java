package com.safar.services.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Server-side price for a driver-hire booking (menuDescription.type = DRIVER_HIRE).
 *
 * Unlike the other bespoke flows, the browser's breakdown is NOT trusted: the
 * total is recomputed here from the trip fields, and the breakdown in
 * menuDescription is replaced with the server's. Keep the numbers in sync with
 * safar-web app/services/driver-hire/catalog.ts (it only shows the estimate).
 *
 * LOCAL (in-city, by the hour): 4-hour base per driver + per extra hour, 4-12 hrs.
 *   Night charge per driver when the shift runs past 22:00 or starts before 06:00.
 * OUTSTATION (by the day, up to 12 driving hrs/day): per-day rate per driver,
 *   + night allowance for every night away (days - 1), 1-15 days.
 * LUXURY cars add 25% to the driver fee. GST 18%, 60% advance.
 * Fuel, tolls, parking and permits are paid by the customer directly.
 */
public final class DriverHirePricing {

    private DriverHirePricing() {}

    public static final long LOCAL_BASE_PAISE       = 59_900;   // ₹599 / driver / 4 hrs
    public static final int  LOCAL_BASE_HOURS       = 4;
    public static final long LOCAL_EXTRA_HOUR_PAISE = 12_500;   // ₹125 / driver / extra hr
    public static final int  LOCAL_MIN_HOURS        = 4;
    public static final int  LOCAL_MAX_HOURS        = 12;
    public static final long NIGHT_CHARGE_PAISE     = 20_000;   // ₹200 / driver, late or early shift

    public static final long OUTSTATION_DAY_PAISE   = 129_900;  // ₹1,299 / driver / day
    public static final long NIGHT_ALLOWANCE_PAISE  = 30_000;   // ₹300 / driver / night away
    public static final int  OUTSTATION_MAX_DAYS    = 15;

    public static final int  LUXURY_SURCHARGE_PCT   = 25;
    public static final int  GST_PCT                = 18;
    public static final int  ADVANCE_PCT            = 60;
    public static final int  MAX_DRIVERS            = 10;

    static final Set<String> MODES         = Set.of("LOCAL", "OUTSTATION");
    static final Set<String> CAR_TYPES     = Set.of("HATCHBACK", "SEDAN", "SUV", "LUXURY");
    static final Set<String> TRANSMISSIONS = Set.of("MANUAL", "AUTOMATIC");

    private static final ObjectMapper JSON = new ObjectMapper();

    public record Breakdown(long driverFee, long luxurySurcharge, long nightCharges, long service,
                            long gst, long total, long advance, long balance) {
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("driverFee", driverFee);
            m.put("luxurySurcharge", luxurySurcharge);
            m.put("nightCharges", nightCharges);
            m.put("service", service);
            m.put("gst", gst);
            m.put("total", total);
            m.put("advance", advance);
            m.put("balance", balance);
            return m;
        }
    }

    /** Server breakdown + menuDescription with its `breakdown` replaced by the server's. */
    public record Priced(Breakdown breakdown, String menuDescription) {}

    /**
     * @param arrivalSlot "HH:mm" (eventTime); used for the local night charge
     * @throws IllegalArgumentException when the trip fields are missing or out of range
     */
    public static Priced price(String menuDescription, String arrivalSlot) {
        Map<String, Object> md;
        try {
            md = JSON.readValue(menuDescription, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid driver booking details");
        }
        String mode = str(md.get("mode"));
        String carType = str(md.get("carType"));
        String transmission = str(md.get("transmission"));
        int count = intVal(md.get("count"));
        if (!MODES.contains(mode)) throw new IllegalArgumentException("Choose a trip type (local or outstation)");
        if (!CAR_TYPES.contains(carType)) throw new IllegalArgumentException("Choose your car type");
        if (!TRANSMISSIONS.contains(transmission)) throw new IllegalArgumentException("Choose manual or automatic");
        if (count < 1 || count > MAX_DRIVERS) throw new IllegalArgumentException("Drivers must be between 1 and " + MAX_DRIVERS);

        long perDriver;
        long nightPerDriver;
        if ("LOCAL".equals(mode)) {
            int hours = intVal(md.get("hours"));
            if (hours < LOCAL_MIN_HOURS || hours > LOCAL_MAX_HOURS) {
                throw new IllegalArgumentException("Local hours must be between " + LOCAL_MIN_HOURS + " and " + LOCAL_MAX_HOURS);
            }
            perDriver = LOCAL_BASE_PAISE + (long) Math.max(0, hours - LOCAL_BASE_HOURS) * LOCAL_EXTRA_HOUR_PAISE;
            nightPerDriver = isNightShift(arrivalSlot, hours) ? NIGHT_CHARGE_PAISE : 0;
            md.remove("days");
        } else {
            int days = intVal(md.get("days"));
            if (days < 1 || days > OUTSTATION_MAX_DAYS) {
                throw new IllegalArgumentException("Outstation days must be between 1 and " + OUTSTATION_MAX_DAYS);
            }
            String destination = str(md.get("destination"));
            if (destination == null || destination.isBlank()) throw new IllegalArgumentException("Enter the destination city");
            if (destination.length() > 100) throw new IllegalArgumentException("Destination is too long");
            perDriver = OUTSTATION_DAY_PAISE * days;
            nightPerDriver = NIGHT_ALLOWANCE_PAISE * (days - 1);
            md.remove("hours");
        }

        long driverFee = perDriver * count;
        long luxury = "LUXURY".equals(carType) ? driverFee * LUXURY_SURCHARGE_PCT / 100 : 0;
        long night = nightPerDriver * count;
        long service = driverFee + luxury + night;
        long gst = Math.round(service * GST_PCT / 100.0);
        long total = service + gst;
        long advance = Math.round(total * ADVANCE_PCT / 100.0);
        Breakdown b = new Breakdown(driverFee, luxury, night, service, gst, total, advance, total - advance);

        md.put("breakdown", b.toMap());
        try {
            return new Priced(b, JSON.writeValueAsString(md));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid driver booking details");
        }
    }

    /** True when a local shift starting at "HH:mm" starts before 06:00 or runs past 22:00. */
    static boolean isNightShift(String arrivalSlot, int hours) {
        if (arrivalSlot == null || !arrivalSlot.matches("\\d{1,2}:\\d{2}")) return false;
        String[] p = arrivalSlot.split(":");
        double start = Integer.parseInt(p[0]) + Integer.parseInt(p[1]) / 60.0;
        return start < 6 || start + hours > 22;
    }

    private static String str(Object o) {
        return o instanceof String s ? s.trim() : null;
    }

    private static int intVal(Object o) {
        if (o instanceof Number n) return n.intValue();
        if (o instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { }
        }
        return 0;
    }
}
