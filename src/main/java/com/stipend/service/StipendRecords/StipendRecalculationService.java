package com.stipend.service.StipendRecords;

import com.stipend.service.DTO.StipendRecalculationResultDTO;
import com.stipend.service.DTO.StipendRunReportDTO;
import com.stipend.service.Enum.StipendStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;

/**
 * On-demand (admin or finance) recalculation of one closed month, for when data arrives after the
 * nightly run (for example attendance filled in during the day). It does what the
 * scheduler does for that month: CALCULATED stipends are recalculated, APPROVED, PAID
 * and CANCELLED ones are left alone, and the month's run report is replaced.
 * <p>
 * The current and future months are refused: they are not over yet, and a half-month
 * CALCULATED stipend could be approved by mistake.
 */
@Service
public class StipendRecalculationService {

    private static final Logger log = LoggerFactory.getLogger(StipendRecalculationService.class);

    private final MonthlyStipendService monthlyStipendService;
    private final Clock clock;

    // Two constructors: Spring must be told which one to use, or it looks for a no-arg one.
    @Autowired
    public StipendRecalculationService(
            MonthlyStipendService monthlyStipendService,
            @Value("${app.registration.business-time-zone:Africa/Kigali}") String businessTimeZone
    ) {
        this(monthlyStipendService, Clock.system(ZoneId.of(businessTimeZone)));
    }

    StipendRecalculationService(MonthlyStipendService monthlyStipendService, Clock clock) {
        this.monthlyStipendService = monthlyStipendService;
        this.clock = clock;
    }

    /** Not transactional itself: the calculation commits in its own transaction, so a clash surfaces here. */
    public StipendRecalculationResultDTO recalculate(int year, int month, String triggeredBy) {
        if (month < 1 || month > 12) {
            throw new IllegalArgumentException("month must be between 1 and 12");
        }
        YearMonth period = YearMonth.of(year, month);
        YearMonth current = YearMonth.from(LocalDate.now(clock));
        if (!period.isBefore(current)) {
            throw new IllegalArgumentException("Only a month that has ended can be calculated; " + period
                    + " is not over yet. It is calculated automatically on the 2nd of the following month.");
        }

        log.info("Manual stipend calculation for {} requested by {}", period, triggeredBy);
        MonthlyStipendService.StipendRunResult result;
        try {
            result = monthlyStipendService.calculate(period, null);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Another calculation of " + period + " ran at the same time. Try again.", e);
        }

        long calculated = result.stipends().stream()
                .filter(s -> s.getStatus() == StipendStatus.CALCULATED)
                .count();
        long unchanged = result.stipends().size() - calculated;
        log.info("Manual stipend calculation for {} by {}: {} calculated, {} left unchanged, {} issue(s)",
                period, triggeredBy, calculated, unchanged, result.issues().size());

        return new StipendRecalculationResultDTO(
                year,
                month,
                triggeredBy,
                Instant.now(clock),
                calculated,
                unchanged,
                StipendRunReportDTO.of(year, month, result.issues()));
    }
}
