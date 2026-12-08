package com.stipend.service.DTO;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Result of an on-demand calculation of one month")
public record StipendRecalculationResultDTO(
        int year,
        int month,
        @Schema(description = "Token subject of the user who triggered the calculation")
        String triggeredBy,
        Instant calculatedAt,
        @Schema(description = "Stipends created or recalculated (status CALCULATED)")
        long stipendsCalculated,
        @Schema(description = "APPROVED, PAID or CANCELLED stipends, which a calculation never changes")
        long stipendsUnchanged,
        @Schema(description = "The month's new run report, as GET /api/v1/stipend-runs/{year}/{month}/report returns it")
        StipendRunReportDTO report
) {
}
