package com.stipend.service.StipendRecords;

import java.util.UUID;

/**
 * A cohort's stipend settings (policy, base amount, currency or eligibility) may have changed
 * (in-process Spring event). Months whose run report still says the cohort or one of its students
 * could not be calculated are recalculated, so a stale "no stipend settings" warning clears itself.
 */
public record StipendSettingsChangedEvent(UUID cohortId) {
}
