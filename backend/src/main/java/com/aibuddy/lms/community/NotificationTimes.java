package com.aibuddy.lms.community;

import com.aibuddy.lms.IndiaTime;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

final class NotificationTimes {
    private static final Pattern LECTURE = Pattern.compile("\\n(\\S+) \\(UTC\\), (\\d+ minutes)\\z");
    private static final Pattern MAINTENANCE = Pattern.compile(
            "\\n\\nStart: ([^\\n]+)\\nEnd: ([^\\n]+)\\nTimezone: [^\\n]+\\z");
    private static final DateTimeFormatter LEGACY_MAINTENANCE =
            DateTimeFormatter.ofPattern("d MMM uuuu, HH:mm XXX", Locale.ENGLISH);

    private NotificationTimes() {}

    static String inIndiaTime(String kind, String detail) {
        if (detail == null) return null;
        try {
            if ("LECTURE_SCHEDULED".equals(kind)) {
                var match = LECTURE.matcher(detail);
                if (match.find()) {
                    return detail.substring(0, match.start()) + "\n"
                            + IndiaTime.DATE_TIME.format(Instant.parse(match.group(1))) + ", " + match.group(2);
                }
            }
            if (kind.startsWith("MAINTENANCE_")) {
                var match = MAINTENANCE.matcher(detail);
                if (match.find()) {
                    return detail.substring(0, match.start()) + "\n\nStart: " + legacyTime(match.group(1))
                            + "\nEnd: " + legacyTime(match.group(2));
                }
            }
        } catch (DateTimeException ignored) {
            // Retain the original snapshot if it does not match the earlier machine-generated format.
        }
        return detail;
    }

    private static String legacyTime(String value) {
        var offsetOnly = value.replaceFirst(" \\S+ \\((Z|[+-]\\d{2}:\\d{2})\\)$", " $1");
        return IndiaTime.DATE_TIME.format(OffsetDateTime.parse(offsetOnly, LEGACY_MAINTENANCE));
    }
}
