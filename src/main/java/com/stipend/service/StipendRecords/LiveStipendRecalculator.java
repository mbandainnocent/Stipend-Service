package com.stipend.service.StipendRecords;

import com.stipend.service.Enum.StipendRunIssueType;
import com.stipend.service.Repository.StipendRunIssueRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps stipends current as attendance arrives: once an attendance change has committed,
 * the cohort's stipends for that month are recalculated (current month included), so the
 * amount reflects every present, late, absent or unmarked day as soon as it is recorded.
 * <p>
 * The whole cohort is recalculated, not just the student, because a new class day also
 * gives everyone in the group who is not marked yet an unmarked day. Changes are collected
 * and recalculated every {@code app.stipend.live-recalculation.delay-ms} (default 2s), so a
 * register of 30 students costs one recalculation, not 30.
 * <p>
 * When a cohort's stipend settings change, every month whose report still says the cohort (or
 * one of its students) could not be calculated is recalculated too, so the warning clears.
 * <p>
 * APPROVED, PAID and CANCELLED stipends are never changed. A recalculation that fails is
 * retried on the next ticks, up to {@code app.stipend.live-recalculation.max-attempts}. This
 * matters for closed months: the nightly run only calculates the month that just ended, so a
 * dropped live update of an older month (for example attendance backfilled for August in
 * December) would otherwise never be applied.
 */
@Component
@ConditionalOnProperty(name = "app.stipend.live-recalculation.enabled", havingValue = "true", matchIfMissing = true)
public class LiveStipendRecalculator {

    private static final Logger log = LoggerFactory.getLogger(LiveStipendRecalculator.class);

    record CohortMonth(UUID cohortId, YearMonth period) {
    }

    private final MonthlyStipendService monthlyStipendService;
    private final StipendRunIssueRepository runIssueRepository;
    private final int maxAttempts;
    private final Set<CohortMonth> pending = ConcurrentHashMap.newKeySet();
    private final Map<CohortMonth, Integer> failures = new ConcurrentHashMap<>();

    public LiveStipendRecalculator(MonthlyStipendService monthlyStipendService,
                                   StipendRunIssueRepository runIssueRepository,
                                   @Value("${app.stipend.live-recalculation.max-attempts:5}") int maxAttempts) {
        this.monthlyStipendService = monthlyStipendService;
        this.runIssueRepository = runIssueRepository;
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    /** Runs only after the attendance change has committed; a rolled-back change queues nothing. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAttendanceChanged(AttendanceChangedEvent event) {
        if (event.cohortId() == null || event.date() == null) {
            return;
        }
        pending.add(new CohortMonth(event.cohortId(), YearMonth.from(event.date())));
    }

    /** Recalculates the months whose report still flags the cohort or one of its students as not calculated. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onStipendSettingsChanged(StipendSettingsChangedEvent event) {
        if (event.cohortId() == null) {
            return;
        }
        List<Object[]> periods = runIssueRepository.findPeriodsWithIssues(event.cohortId(),
                List.of(StipendRunIssueType.COHORT_SKIPPED, StipendRunIssueType.STUDENT_SKIPPED));
        for (Object[] row : periods) {
            pending.add(new CohortMonth(event.cohortId(),
                    YearMonth.of(((Number) row[0]).intValue(), ((Number) row[1]).intValue())));
        }
    }

    @Scheduled(fixedDelayString = "${app.stipend.live-recalculation.delay-ms:2000}")
    public void recalculatePending() {
        List<CohortMonth> batch = new ArrayList<>();
        for (CohortMonth item : pending) {
            if (pending.remove(item)) {
                batch.add(item);
            }
        }
        for (CohortMonth item : batch) {
            try {
                var result = monthlyStipendService.calculateCohort(item.period(), item.cohortId());
                failures.remove(item);
                log.info("Live stipend update for cohort {} in {}: {} stipend(s)",
                        item.cohortId(), item.period(), result.stipends().size());
            } catch (RuntimeException e) {
                int attempts = failures.merge(item, 1, Integer::sum);
                if (attempts < maxAttempts) {
                    log.warn("Live stipend update for cohort {} in {} failed (attempt {}/{}); retrying",
                            item.cohortId(), item.period(), attempts, maxAttempts, e);
                    pending.add(item);
                } else {
                    failures.remove(item);
                    log.error("Live stipend update for cohort {} in {} failed {} times; giving up. Recalculate it "
                                    + "with POST /api/v1/stipend-runs/{}/{}/calculate",
                            item.cohortId(), item.period(), attempts,
                            item.period().getYear(), item.period().getMonthValue(), e);
                }
            }
        }
    }

    /** For tests. */
    Set<CohortMonth> pending() {
        return Set.copyOf(pending);
    }
}
