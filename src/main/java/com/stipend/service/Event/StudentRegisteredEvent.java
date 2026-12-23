package com.stipend.service.Event;


import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.stipend.service.Model.GroupMove;

public record StudentRegisteredEvent(
        UUID eventId,
        UUID studentId,
        String firstName,
        String lastName,
        UUID programId,
        UUID cohortId,
        Instant registeredAt,
        Instant cohortStartDate,
        Instant cohortEndDate,
        Instant registrationDate,
        Boolean stipendEligible,
        BigDecimal monthlyStipendAmount,
        String stipendCurrency,
        int version,
        UUID groupId,
        String groupName,
        UUID trackId,
        String trackName,
        LocalDate enrolledOn,
        LocalDate leftOn,
        // Earlier groups, oldest first. Null from an attendance service that does not send them.
        List<GroupMove> groupMoves
) {
    /** An event without group and enrolment information (sent before groups existed). */
    public StudentRegisteredEvent(UUID eventId, UUID studentId, String firstName, String lastName, UUID programId,
                                  UUID cohortId, Instant registeredAt, Instant cohortStartDate, Instant cohortEndDate,
                                  Instant registrationDate, Boolean stipendEligible, BigDecimal monthlyStipendAmount,
                                  String stipendCurrency, int version) {
        this(eventId, studentId, firstName, lastName, programId, cohortId, registeredAt, cohortStartDate,
                cohortEndDate, registrationDate, stipendEligible, monthlyStipendAmount, stipendCurrency, version,
                null, null, null, null, null, null, null);
    }
}
