package com.stipend.service.Controller;

import com.stipend.service.DTO.StipendRecalculationResultDTO;
import com.stipend.service.DTO.StipendRunReportDTO;
import com.stipend.service.Repository.StipendRunIssueRepository;
import com.stipend.service.StipendRecords.StipendRecalculationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

/** The report of the latest stipend calculation of a month, and a trigger to recalculate one. */
@RestController
@RequestMapping("/api/v1/stipend-runs")
@Tag(name = "Stipend runs")
public class StipendRunReportController {

    private final StipendRunIssueRepository issueRepository;
    private final StipendRecalculationService recalculationService;

    public StipendRunReportController(StipendRunIssueRepository issueRepository,
                                      StipendRecalculationService recalculationService) {
        this.issueRepository = issueRepository;
        this.recalculationService = recalculationService;
    }

    @GetMapping("/{year}/{month}/report")
    @Operation(summary = "Report of the month's latest stipend calculation",
            description = "Unmarked days (student, group, track, date, trainer) that were charged as absences, "
                    + "cohorts skipped for missing configuration, and students that could not be calculated.")
    @Transactional(readOnly = true)
    public ResponseEntity<StipendRunReportDTO> report(@PathVariable int year, @PathVariable int month) {
        if (month < 1 || month > 12) {
            throw new IllegalArgumentException("month must be between 1 and 12");
        }
        return ResponseEntity.ok(StipendRunReportDTO.of(year, month,
                issueRepository.findByPeriodYearAndPeriodMonthOrderByTypeAscIssueDateAscStudentNameAsc(year, month)));
    }

    @PostMapping("/{year}/{month}/calculate")
    @Operation(summary = "Calculate a closed month now (ADMIN or FINANCE)",
            description = "Runs the same calculation as the nightly scheduler for one month that has ended, so data "
                    + "entered since the last run shows up without waiting. CALCULATED stipends are recalculated; "
                    + "APPROVED, PAID and CANCELLED ones are never changed. Replaces the month's run report. "
                    + "400 for the current or a future month, 409 if another calculation of the month ran at the "
                    + "same moment.")
    public ResponseEntity<StipendRecalculationResultDTO> calculate(@PathVariable int year, @PathVariable int month,
                                                                   Principal principal) {
        return ResponseEntity.ok(recalculationService.recalculate(year, month, principal.getName()));
    }
}
