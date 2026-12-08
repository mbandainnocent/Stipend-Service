package com.stipend.service.service;

import com.stipend.service.DTO.ApproveStipendRequestDTO;
import com.stipend.service.DTO.BulkApproveStipendsRequestDTO;
import com.stipend.service.Enum.StipendStatus;
import com.stipend.service.Exception.InvalidStipendTransitionException;
import com.stipend.service.Model.MonthlyStipend;
import com.stipend.service.Repository.MonthlyStipendRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Current-month stipends change live with attendance, so they cannot be approved until the month ends. */
class FinanceStipendApprovalMonthTest {

    // 8 December 2026 in Kigali.
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-08T10:00:00Z"), ZoneId.of("Africa/Kigali"));
    private static final UUID COHORT = UUID.randomUUID();

    private MonthlyStipendRepository repository;
    private FinanceStipendWorkflowService service;

    @BeforeEach
    void setUp() {
        repository = mock(MonthlyStipendRepository.class);
        service = new FinanceStipendWorkflowService(repository, mock(FinanceStipendReadService.class), CLOCK);
    }

    @Test
    void aCurrentMonthStipendCannotBeApproved() {
        MonthlyStipend stipend = stipend(2026, 12);
        when(repository.findByIdForUpdate(stipend.getId())).thenReturn(Optional.of(stipend));

        assertThatThrownBy(() -> service.approve(stipend.getId(), "finance@igire.test",
                new ApproveStipendRequestDTO(null)))
                .isInstanceOf(InvalidStipendTransitionException.class)
                .hasMessageContaining("2026-12");
        assertThat(stipend.getStatus()).isEqualTo(StipendStatus.CALCULATED);
        verify(repository, never()).save(any());
    }

    @Test
    void aClosedMonthStipendCanBeApproved() {
        MonthlyStipend stipend = stipend(2026, 11);
        when(repository.findByIdForUpdate(stipend.getId())).thenReturn(Optional.of(stipend));

        service.approve(stipend.getId(), "finance@igire.test", new ApproveStipendRequestDTO(null));

        assertThat(stipend.getStatus()).isEqualTo(StipendStatus.APPROVED);
    }

    @Test
    void aCurrentMonthCohortCannotBeApprovedInBulk() {
        assertThatThrownBy(() -> service.approveCohortPeriod(COHORT, 2026, 12, "finance@igire.test",
                new BulkApproveStipendsRequestDTO(null, null)))
                .isInstanceOf(InvalidStipendTransitionException.class);
        verify(repository, never()).findCohortPeriodByStatusForUpdate(any(), any(Integer.class), any(Integer.class), any());
    }

    @Test
    void aClosedMonthCohortCanBeApprovedInBulk() {
        MonthlyStipend stipend = stipend(2026, 11);
        when(repository.findCohortPeriodByStatusForUpdate(COHORT, 2026, 11, StipendStatus.CALCULATED))
                .thenReturn(List.of(stipend));

        service.approveCohortPeriod(COHORT, 2026, 11, "finance@igire.test",
                new BulkApproveStipendsRequestDTO(null, null));

        assertThat(stipend.getStatus()).isEqualTo(StipendStatus.APPROVED);
    }

    private static MonthlyStipend stipend(int year, int month) {
        return MonthlyStipend.builder()
                .id(UUID.randomUUID())
                .cohortId(COHORT)
                .stipendYear(year)
                .stipendMonth(month)
                .status(StipendStatus.CALCULATED)
                .build();
    }
}
