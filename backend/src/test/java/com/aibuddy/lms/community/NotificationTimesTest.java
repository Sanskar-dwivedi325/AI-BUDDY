package com.aibuddy.lms.community;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationTimesTest {
    @Test
    void convertsStoredLectureAndMaintenanceSnapshotsAcrossMidnight() {
        assertThat(NotificationTimes.inIndiaTime("LECTURE_SCHEDULED", "Lecture\n2026-12-16T20:00:00Z (UTC), 60 minutes"))
                .isEqualTo("Lecture\n17 Dec 2026, 01:30 IST, 60 minutes");
        assertThat(NotificationTimes.inIndiaTime("MAINTENANCE_NOTICE", """
                Maintenance

                Save your work.

                Start: 16 Dec 2026, 19:00 PST (-08:00)
                End: 16 Dec 2026, 20:00 PST (-08:00)
                Timezone: America/Los_Angeles"""))
                .isEqualTo("Maintenance\n\nSave your work.\n\nStart: 17 Dec 2026, 08:30 IST\nEnd: 17 Dec 2026, 09:30 IST");
    }
}
