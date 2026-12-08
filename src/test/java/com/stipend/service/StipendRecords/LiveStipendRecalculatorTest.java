package com.stipend.service.StipendRecords;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LiveStipendRecalculatorTest {

    private static final UUID COHORT = UUID.randomUUID();
    private static final MonthlyStipendService.StipendRunResult EMPTY =
            new MonthlyStipendService.StipendRunResult(List.of(), List.of());

    private MonthlyStipendService monthlyStipendService;
    private LiveStipendRecalculator recalculator;

    @BeforeEach
    void setUp() {
        monthlyStipendService = mock(MonthlyStipendService.class);
        recalculator = new LiveStipendRecalculator(monthlyStipendService);
    }

    @Test
    void aWholeRegisterCostsOneRecalculationPerCohortAndMonth() {
        when(monthlyStipendService.calculateCohort(any(), any())).thenReturn(EMPTY);
        UUID otherCohort = UUID.randomUUID();
        for (int i = 0; i < 30; i++) {
            recalculator.onAttendanceChanged(new AttendanceChangedEvent(COHORT, LocalDate.of(2026, 12, 8)));
        }
        recalculator.onAttendanceChanged(new AttendanceChangedEvent(COHORT, LocalDate.of(2026, 11, 30)));
        recalculator.onAttendanceChanged(new AttendanceChangedEvent(otherCohort, LocalDate.of(2026, 12, 8)));

        recalculator.recalculatePending();

        verify(monthlyStipendService).calculateCohort(YearMonth.of(2026, 12), COHORT);
        verify(monthlyStipendService).calculateCohort(YearMonth.of(2026, 11), COHORT);
        verify(monthlyStipendService).calculateCohort(YearMonth.of(2026, 12), otherCohort);
        verify(monthlyStipendService, times(3)).calculateCohort(any(), any());
        assertThat(recalculator.pending()).isEmpty();
    }

    @Test
    void nothingQueuedMeansNothingCalculated() {
        recalculator.recalculatePending();

        verifyNoInteractions(monthlyStipendService);
    }

    @Test
    void eventsWithoutCohortOrDateAreIgnored() {
        recalculator.onAttendanceChanged(new AttendanceChangedEvent(null, LocalDate.of(2026, 12, 8)));
        recalculator.onAttendanceChanged(new AttendanceChangedEvent(COHORT, null));

        assertThat(recalculator.pending()).isEmpty();
    }

    @Test
    void aClashWithAnotherCalculationIsRetriedOnTheNextTick() {
        when(monthlyStipendService.calculateCohort(any(), any()))
                .thenThrow(new DataIntegrityViolationException("duplicate key"))
                .thenReturn(EMPTY);
        recalculator.onAttendanceChanged(new AttendanceChangedEvent(COHORT, LocalDate.of(2026, 12, 8)));

        recalculator.recalculatePending();
        assertThat(recalculator.pending()).hasSize(1);

        recalculator.recalculatePending();
        assertThat(recalculator.pending()).isEmpty();
        verify(monthlyStipendService, times(2)).calculateCohort(YearMonth.of(2026, 12), COHORT);
    }

    @Test
    void otherFailuresAreLeftToTheNightlyRun() {
        when(monthlyStipendService.calculateCohort(any(), any())).thenThrow(new IllegalStateException("boom"));
        recalculator.onAttendanceChanged(new AttendanceChangedEvent(COHORT, LocalDate.of(2026, 12, 8)));

        recalculator.recalculatePending();

        assertThat(recalculator.pending()).isEmpty();
    }
}
