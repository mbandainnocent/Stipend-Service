package com.stipend.service.service;

import com.stipend.service.Event.StudentStatusChangedEvent;
import com.stipend.service.Enum.StipendStatus;
import com.stipend.service.Enum.StudentStatus;
import com.stipend.service.Exception.ResourceNotFoundException;
import com.stipend.service.Model.MonthlyStipend;
import com.stipend.service.Model.Student;
import com.stipend.service.Repository.MonthlyStipendRepository;
import com.stipend.service.Repository.StipendRunIssueRepository;
import com.stipend.service.Repository.StudentRegistrationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@Slf4j
public class StudentStatusChangedEventService {

    private static final String EVENT_TYPE = "STUDENT_STATUS_CHANGED";

    /** Stipends of a deleted student that are cancelled: not yet approved by finance. */
    static final List<StipendStatus> CANCELLED_ON_DELETE =
            List.of(StipendStatus.CALCULATED, StipendStatus.NEEDS_RECALCULATION);

    private final StudentStatusChangedEventValidator eventValidator;
    private final ProcessedEventService processedEventService;
    private final StudentRegistrationRepository studentRepository;
    private final MonthlyStipendRepository monthlyStipendRepository;
    private final StipendRunIssueRepository runIssueRepository;

    public StudentStatusChangedEventService(
            StudentStatusChangedEventValidator eventValidator,
            ProcessedEventService processedEventService,
            StudentRegistrationRepository studentRepository,
            MonthlyStipendRepository monthlyStipendRepository,
            StipendRunIssueRepository runIssueRepository) {
        this.eventValidator = eventValidator;
        this.processedEventService = processedEventService;
        this.studentRepository = studentRepository;
        this.monthlyStipendRepository = monthlyStipendRepository;
        this.runIssueRepository = runIssueRepository;
    }

    @Transactional
    public void process(StudentStatusChangedEvent event) {
        eventValidator.validate(event);

        if (processedEventService.isProcessed(event.eventId())) {
            log.info("Student status event {} already processed", event.eventId());
            return;
        }

        Student student = studentRepository.findById(event.studentId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Student not found: " + event.studentId()
                ));

        if (event.version() <= student.getStatusVersion()) {
            log.info(
                    "Ignoring stale student status event {} at version {} for student {} "
                            + "with current status version {}",
                    event.eventId(),
                    event.version(),
                    event.studentId(),
                    student.getStatusVersion()
            );
        } else {
            student.setStatus(event.status());
            if (event.status() == StudentStatus.DROPPED_OUT && event.effectiveDate() != null) {
                // Stipends are still paid, prorated, up to this day.
                student.setLeftOn(event.effectiveDate());
            } else if (event.status() == StudentStatus.ACTIVE) {
                student.setLeftOn(null);
            }
            student.setStipendEligible(
                    event.status() == StudentStatus.ACTIVE
                            && student.isCohortStipendEligible()
            );
            student.setStatusVersion(event.version());
            studentRepository.save(student);
            if (event.status() == StudentStatus.DELETED) {
                removeDeletedStudent(student);
            }
        }

        processedEventService.markProcessed(event.eventId(), EVENT_TYPE);
    }

    /**
     * A deleted student is no longer a stipend candidate (only ACTIVE and DROPPED_OUT are), so
     * no new stipend is calculated. Their unapproved stipends are cancelled so totals stop
     * counting them, and they are removed from the run reports. APPROVED and PAID stipends are
     * money already committed or paid: they are kept for finance to handle.
     */
    private void removeDeletedStudent(Student student) {
        Instant now = Instant.now();
        List<MonthlyStipend> open = monthlyStipendRepository.findByStudentIdAndStatusInForUpdate(
                student.getStudentId(), CANCELLED_ON_DELETE);
        for (MonthlyStipend stipend : open) {
            stipend.setStatus(StipendStatus.CANCELLED);
            stipend.setUpdatedAt(now);
        }
        monthlyStipendRepository.saveAll(open);
        int issues = runIssueRepository.deleteByStudentId(student.getStudentId());
        long approved = monthlyStipendRepository.countByStudentIdAndStatus(
                student.getStudentId(), StipendStatus.APPROVED);
        if (approved > 0) {
            log.warn("Student {} was deleted with {} APPROVED stipend(s) not yet paid; finance must decide on them",
                    student.getStudentId(), approved);
        }
        log.info("Student {} deleted: {} stipend(s) cancelled, {} run report issue(s) removed",
                student.getStudentId(), open.size(), issues);
    }
}
