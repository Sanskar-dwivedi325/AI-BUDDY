package com.aibuddy.lms;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class IndiaTime {
    public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    public static final DateTimeFormatter DATE_TIME = DateTimeFormatter
            .ofPattern("d MMM uuuu, HH:mm 'IST'", Locale.ENGLISH).withZone(ZONE);

    private IndiaTime() {}
}
