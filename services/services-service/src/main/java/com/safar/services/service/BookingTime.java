package com.safar.services.service;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.Locale;

/** Reads a booking's start time as typed on the site ("09:00", "9:00", "9:00 AM"). */
public final class BookingTime {

    private static final DateTimeFormatter AMPM = new DateTimeFormatterBuilder()
            .parseCaseInsensitive().appendPattern("h:mm[ ]a").toFormatter(Locale.ENGLISH);

    private BookingTime() {}

    /** No or unreadable time = start of the day. */
    public static LocalTime parse(String time) {
        if (time == null || time.isBlank()) return LocalTime.MIDNIGHT;
        String t = time.trim();
        try { return LocalTime.parse(t, AMPM); }
        catch (Exception ignored) { }
        try { return LocalTime.parse(t.length() == 4 ? "0" + t : t.length() > 5 ? t.substring(0, 5) : t); }
        catch (Exception ignored) { }
        return LocalTime.MIDNIGHT;
    }
}
