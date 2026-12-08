package com.stipend.service.StipendRecords;

import com.stipend.service.DTO.StipendRecalculationResultDTO;
import com.stipend.service.Enum.StipendRunIssueType;
import com.stipend.service.Enum.StipendStatus;
import com.stipend.service.Model.MonthlyStipend;
import com.stipend.service.Model.StipendRunIssue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StipendRecalculationServiceTest {

    private static final ZoneId KIGALI = ZoneId.of("Africa/Kigali");
    // 8 December 2026, 18:00 in Kigali.
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-08T16:00:00Z"), KIGALI);

    private MonthlyStipendService monthlyStipendService;
    private StipendRecalculationService service;

    @BeforeEach
    void setUp() {
        monthlyStipendService = mock(MonthlyStipendService.class);
        service = new StipendRecalculationService(monthlyStipendService, CLOCK);
    }

    @Test
    void calculatesAClosedMonthAndCountsLockedStipendsSeparately() {
        StipendRunIssue unmarked = StipendRunIssue.builder()
                .type(StipendRunIssueType.UNMARKED_DAY)
                .studentId(UUID.randomUUID())
                .build();
        when(monthlyStipendService.calculate(YearMonth.of(2026, 11), null))
                .thenReturn(new MonthlyStipendService.StipendRunResult(
                        List.of(stipend(StipendStatus.CALCULATED), stipend(StipendStatus.CALCULATED),
                                stipend(StipendStatus.APPROVED), stipend(StipendStatus.PAID)),
                        List.of(unmarked)));

        StipendRecalculationResultDTO result = service.recalculate(2026, 11, "admin@igire.test");

        assertThat(result.year()).isEqualTo(2026);
        assertThat(result.month()).isEqualTo(11);
        assertThat(result.triggeredBy()).isEqualTo("admin@igire.test");
        assertThat(result.stipendsCalculated()).isEqualTo(2);
        assertThat(result.stipendsUnchanged()).isEqualTo(2);
        assertThat(result.report().unmarkedDays()).hasSize(1);
        assertThat(result.report().skippedCohorts()).isEmpty();
    }

    @Test
    void anEarlierYearIsAllowed() {
        when(monthlyStipendService.calculate(any(), isNull()))
                .thenReturn(new MonthlyStipendService.StipendRunResult(List.of(), List.of()));

        service.recalculate(2025, 12, "admin@igire.test");

        verify(monthlyStipendService).calculate(YearMonth.of(2025, 12), null);
    }

    @Test
    void theCurrentMonthIsRefused() {
        assertThatThrownBy(() -> service.recalculate(2026, 12, "admin@igire.test"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not over yet");
        verifyNoInteractions(monthlyStipendService);
    }

    @Test
    void aFutureMonthIsRefused() {
        assertThatThrownBy(() -> service.recalculate(2027, 1, "admin@igire.test"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(monthlyStipendService);
    }

    @Test
    void anInvalidMonthIsRefused() {
        assertThatThrownBy(() -> service.recalculate(2026, 13, "admin@igire.test"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("between 1 and 12");
        verifyNoInteractions(monthlyStipendService);
    }

    @Test
    void aClashWithAnotherCalculationIsAConflict() {
        when(monthlyStipendService.calculate(any(), isNull()))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThatThrownBy(() -> service.recalculate(2026, 11, "admin@igire.test"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    private static MonthlyStipend stipend(StipendStatus status) {
        MonthlyStipend stipend = new MonthlyStipend();
        stipend.setStatus(status);
        return stipend;
    }
}
