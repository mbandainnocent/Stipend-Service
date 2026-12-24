package com.stipend.service.StipendRecords;

import com.stipend.service.Enum.AttendanceStatus;
import com.stipend.service.Enum.StipendStatus;
import com.stipend.service.Model.AttendanceRecord;
import com.stipend.service.Model.MonthlyStipend;
import com.stipend.service.Model.StipendPolicy;
import com.stipend.service.Model.StipendTier;
import com.stipend.service.Model.Student;
import com.stipend.service.Repository.AttendanceRecordRepository;
import com.stipend.service.Repository.MonthlyStipendRepository;
import com.stipend.service.Repository.StipendPolicyRepository;
import com.stipend.service.Repository.StudentRegistrationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(MonthlyStipendService.class)
@Testcontainers(disabledWithoutDocker = true)
class MonthlyStipendConcurrencyIntegrationTest {

    private static final YearMonth PERIOD = YearMonth.of(2025, 1);

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    @Autowired
    private StudentRegistrationRepository studentRepository;

    @Autowired
    private AttendanceRecordRepository attendanceRepository;

    @Autowired
    private StipendPolicyRepository policyRepository;

    @Autowired
    private MonthlyStipendRepository stipendRepository;

    @Autowired
    private MonthlyStipendService stipendService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void overlappingCalculationsAllSucceedAndLeaveOneRecordPerStudent() throws Exception {
        UUID cohortId = UUID.randomUUID();
        UUID programId = UUID.randomUUID();
        StipendPolicy policy = savePolicy(cohortId, programId);
        List<UUID> students = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            students.add(saveStudentWithAttendance(cohortId, programId));
        }

        // The first round inserts, the later ones update: both used to fail when they overlapped.
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 3; round++) {
                List<Future<Integer>> results = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    results.add(executor.submit(() -> stipendService.calculateCohort(PERIOD, cohortId).stipends().size()));
                }
                for (Future<Integer> result : results) {
                    assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(30);
                }
            }
        } finally {
            executor.shutdownNow();
        }

        List<MonthlyStipend> persisted = stipendsOf(cohortId);
        assertThat(persisted).extracting(MonthlyStipend::getStudentId).containsExactlyInAnyOrderElementsOf(students);
        MonthlyStipend record = persisted.get(0);
        assertThat(record.getPolicyId()).isEqualTo(policy.getPolicyId());
        assertThat(record.getStipendYear()).isEqualTo(PERIOD.getYear());
        assertThat(record.getStipendMonth()).isEqualTo(PERIOD.getMonthValue());
        // 4 class days, 1 absence + 1 absence with notice = 2 effective absences.
        assertThat(record.getAbsenceCount()).isEqualByComparingTo("2");
        assertThat(record.getScheduledTrainingDays()).isEqualTo(4);
        assertThat(record.getEligibleTrainingDays()).isEqualTo(4);
        assertThat(record.getCreditedAttendanceDays()).isEqualByComparingTo("2");
        assertThat(record.getAttendancePercentage()).isEqualByComparingTo("50");
        assertThat(record.getUnauthorizedAbsenceDays()).isEqualByComparingTo("2");
        assertThat(record.getBaseAmount()).isEqualByComparingTo("40000.00");
        assertThat(record.getDailyValue()).isEqualByComparingTo("10000");
        assertThat(record.getPaymentPercentage()).isEqualByComparingTo("50.00");
        assertThat(record.getCalculatedAmount()).isEqualByComparingTo("20000.00");
        assertThat(record.getCurrency()).isEqualTo("RWF");
        assertThat(record.getStatus()).isEqualTo(StipendStatus.CALCULATED);
        assertThat(record.getCalculatedAt()).isNotNull();
        assertThat(record.getUpdatedAt()).isNotNull();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void anApprovalMadeWhileACalculationRunsIsKept() throws Exception {
        UUID cohortId = UUID.randomUUID();
        UUID programId = UUID.randomUUID();
        savePolicy(cohortId, programId);
        saveStudentWithAttendance(cohortId, programId);
        stipendService.calculateCohort(PERIOD, cohortId);
        UUID stipendId = stipendsOf(cohortId).get(0).getId();

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> calculation = new TransactionTemplate(transactionManager).execute(status -> {
                MonthlyStipend stipend = stipendRepository.findByIdForUpdate(stipendId).orElseThrow();
                stipend.setStatus(StipendStatus.APPROVED);
                stipend.setApprovedBy("finance@example.com");
                stipendRepository.saveAndFlush(stipend);
                Future<?> running = executor.submit(() -> stipendService.calculateCohort(PERIOD, cohortId));
                // Still waiting for this approval to commit.
                assertThatThrownBy(() -> running.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return running;
            });
            calculation.get(20, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        MonthlyStipend kept = stipendsOf(cohortId).get(0);
        assertThat(kept.getStatus()).isEqualTo(StipendStatus.APPROVED);
        assertThat(kept.getApprovedBy()).isEqualTo("finance@example.com");
    }

    private List<MonthlyStipend> stipendsOf(UUID cohortId) {
        return stipendRepository.findAll().stream()
                .filter(stipend -> cohortId.equals(stipend.getCohortId()))
                .toList();
    }

    private StipendPolicy savePolicy(UUID cohortId, UUID programId) {
        StipendPolicy policy = StipendPolicy.builder()
                .programId(programId)
                .cohortId(cohortId)
                .enabled(true)
                .effectiveFrom(LocalDate.of(2025, 1, 1))
                .tiers(List.of(
                        tier("0", "50.00"),
                        tier("85", "75.00"),
                        tier("90", "90.00"),
                        tier("95", "100.00")
                ))
                .createdAt(Instant.parse("2025-01-01T00:00:00Z"))
                .updatedAt(Instant.parse("2025-01-01T00:00:00Z"))
                .build();
        policy.getTiers().forEach(tier -> tier.setPolicy(policy));
        return policyRepository.saveAndFlush(policy);
    }

    private UUID saveStudentWithAttendance(UUID cohortId, UUID programId) {
        Student student = studentRepository.save(Student.builder()
                .studentId(UUID.randomUUID())
                .firstName("Test")
                .lastName("Student")
                .programId(programId)
                .cohortId(cohortId)
                .cohortStartDate(LocalDate.of(2025, 1, 1))
                .cohortEndDate(LocalDate.of(2025, 12, 31))
                .registeredAt(Instant.parse("2025-01-01T00:00:00Z"))
                .updatedAt(Instant.parse("2025-01-01T00:00:00Z"))
                .stipendEligible(true)
                .cohortStipendEligible(true)
                .stipendBaseAmount(new BigDecimal("40000.00"))
                .stipendCurrency("RWF")
                .build());
        saveAttendance(student, cohortId, programId, LocalDate.of(2025, 1, 2), AttendanceStatus.PRESENT);
        saveAttendance(student, cohortId, programId, LocalDate.of(2025, 1, 3), AttendanceStatus.ABSENT);
        saveAttendance(student, cohortId, programId, LocalDate.of(2025, 1, 6), AttendanceStatus.PRESENT);
        saveAttendance(student, cohortId, programId, LocalDate.of(2025, 1, 7), AttendanceStatus.ABSENT_COMMUNICATED);
        return student.getStudentId();
    }

    private void saveAttendance(
            Student student,
            UUID cohortId,
            UUID programId,
            LocalDate date,
            AttendanceStatus status
    ) {
        attendanceRepository.save(AttendanceRecord.builder()
                .attendanceId(UUID.randomUUID())
                .studentId(student.getStudentId())
                .cohortId(cohortId)
                .programId(programId)
                .date(date)
                .status(status)
                .createdAt(LocalDateTime.of(date, java.time.LocalTime.NOON))
                .updatedAt(LocalDateTime.of(date, java.time.LocalTime.NOON))
                .build());
    }

    private StipendTier tier(String minimumAttendance, String percentage) {
        return StipendTier.builder()
                .minimumAttendancePercentage(new BigDecimal(minimumAttendance))
                .paymentPercentage(new BigDecimal(percentage))
                .build();
    }
}
