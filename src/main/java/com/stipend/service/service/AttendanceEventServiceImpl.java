package com.stipend.service.service;

import com.stipend.service.StipendRecords.AttendanceChangedEvent;
import org.springframework.context.ApplicationEventPublisher;

import com.stipend.service.Event.AttendanceEvent;
import com.stipend.service.Model.AttendanceRecord;
import com.stipend.service.Repository.AttendanceRecordRepository;
import com.stipend.service.Repository.StudentRegistrationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
public class AttendanceEventServiceImpl implements AttendanceEventService {

    private static final String EVENT_TYPE = "ATTENDANCE_RECORDED";
    private static final Logger logger =
            LoggerFactory.getLogger(AttendanceEventServiceImpl.class);

    private final AttendanceRecordRepository attendanceRecordRepository;
    private final ProcessedEventService processedEventService;
    private final StudentRegistrationRepository studentRepository;
    private final ApplicationEventPublisher eventPublisher;

    public AttendanceEventServiceImpl(
            AttendanceRecordRepository attendanceRecordRepository,
            ProcessedEventService processedEventService,
            StudentRegistrationRepository studentRepository,
            ApplicationEventPublisher eventPublisher) {
        this.attendanceRecordRepository = attendanceRecordRepository;
        this.processedEventService = processedEventService;
        this.studentRepository = studentRepository;
        this.eventPublisher = eventPublisher;
    }

    @Override
    @Transactional
    public void processAttendanceEvent(AttendanceEvent event) {
        if (event == null) {
            throw new IllegalArgumentException("Attendance event cannot be null");
        }

        if (event.attendanceId() == null) {
            throw new IllegalArgumentException("attendanceId is required");
        }

        if (event.eventId() == null
                || event.studentId() == null
                || event.programId() == null
                || event.cohortId() == null
                || event.attendanceStatus() == null
                || event.attendanceDate() == null
                || event.timestamp() == null) {
            throw new IllegalArgumentException(
                    "Attendance event is missing one or more required fields"
            );
        }

        if (event.version() < 1) {
            throw new IllegalArgumentException(
                    "version must be greater than or equal to 1"
            );
        }

        if (processedEventService.isProcessed(event.eventId())) {
            logger.info("Attendance event {} already processed", event.eventId());
            return;
        }

        LocalDateTime eventTime =
                LocalDateTime.ofInstant(event.timestamp(), ZoneOffset.UTC);

        AttendanceRecord record = attendanceRecordRepository
                .findByIdForUpdate(event.attendanceId())
                .orElseGet(() -> AttendanceRecord.builder()
                        .attendanceId(event.attendanceId())
                        .createdAt(eventTime)
                        .build());

        if (event.version() <= record.getEventVersion()) {
            logger.info(
                    "Ignoring stale attendance event {} at version {} for attendance {} "
                            + "with current version {}",
                    event.eventId(),
                    event.version(),
                    event.attendanceId(),
                    record.getEventVersion()
            );
            processedEventService.markProcessed(event.eventId(), EVENT_TYPE);
            if (record.getCohortId() != null && record.getDate() != null) {
                // A re-sent record (admin attendance resync) still refreshes the month's stipends,
                // in case an earlier recalculation never ran. Coalesced per cohort and month.
                eventPublisher.publishEvent(new AttendanceChangedEvent(record.getCohortId(), record.getDate()));
            }
            return;
        }

        record.setStudentId(event.studentId());
        record.setProgramId(event.programId());
        record.setCohortId(event.cohortId());
        record.setStatus(event.attendanceStatus());
        record.setDate(event.attendanceDate());
        record.setUpdatedAt(eventTime);
        record.setEventVersion(event.version());
        record.setSessionTrainerName(event.sessionTrainerName());
        if (event.groupId() != null) {
            record.setGroupId(event.groupId());
            record.setTrackId(event.trackId());
        } else if (record.getGroupId() == null) {
            // Older event without a group: use the student's group when known.
            studentRepository.findById(event.studentId()).ifPresent(student -> {
                record.setGroupId(student.getGroupId());
                record.setTrackId(student.getTrackId());
            });
        }

        attendanceRecordRepository.saveAndFlush(record);
        processedEventService.markProcessed(event.eventId(), EVENT_TYPE);
        // Recalculates the cohort's stipend for that month once this transaction commits.
        eventPublisher.publishEvent(new AttendanceChangedEvent(record.getCohortId(), record.getDate()));
    }
}
