package com.stipend.service.StipendRecords;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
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
 * APPROVED, PAID and CANCELLED stipends are never changed. A recalculation that fails is
 * logged and left to the nightly run, except a clash with a concurrent calculation, which
 * is retried on the next tick.
 */
@Component
@ConditionalOnProperty(name = "app.stipend.live-recalculation.enabled", havingValue = "true", matchIfMissing = true)
public class LiveStipendRecalculator {

    private static final Logger log = LoggerFactory.getLogger(LiveStipendRecalculator.class);

    record CohortMonth(UUID cohortId, YearMonth period) {
    }

    private final MonthlyStipendService monthlyStipendService;
    private final Set<CohortMonth> pending = ConcurrentHashMap.newKeySet();

    public LiveStipendRecalculator(MonthlyStipendService monthlyStipendService) {
        this.monthlyStipendService = monthlyStipendService;
    }

    /** Runs only after the attendance change has committed; a rolled-back change queues nothing. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAttendanceChanged(AttendanceChangedEvent event) {
        if (event.cohortId() == null || event.date() == null) {
            return;
        }
        pending.add(new CohortMonth(event.cohortId(), YearMonth.from(event.date())));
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
                log.info("Live stipend update for cohort {} in {}: {} stipend(s)",
                        item.cohortId(), item.period(), result.stipends().size());
            } catch (DataIntegrityViolationException e) {
                log.warn("Live stipend update for cohort {} in {} clashed with another calculation; retrying",
                        item.cohortId(), item.period());
                pending.add(item);
            } catch (RuntimeException e) {
                log.error("Live stipend update for cohort {} in {} failed; the nightly run will retry",
                        item.cohortId(), item.period(), e);
            }
        }
    }

    /** For tests. */
    Set<CohortMonth> pending() {
        return Set.copyOf(pending);
    }
}
