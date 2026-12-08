package com.stipend.service.StipendRecords;

import java.time.LocalDate;
import java.util.UUID;

/** An attendance record of this cohort on this date was created or changed (in-process Spring event). */
public record AttendanceChangedEvent(UUID cohortId, LocalDate date) {
}
