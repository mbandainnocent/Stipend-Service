package com.stipend.service.Repository;

import com.stipend.service.Enum.StipendRunIssueType;
import com.stipend.service.Model.StipendRunIssue;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface StipendRunIssueRepository extends JpaRepository<StipendRunIssue, UUID> {

    @Modifying
    @Query("delete from StipendRunIssue issue where issue.periodYear = :year and issue.periodMonth = :month")
    int deleteByPeriod(@Param("year") int year, @Param("month") int month);

    @Modifying
    @Query("delete from StipendRunIssue issue where issue.periodYear = :year and issue.periodMonth = :month "
            + "and issue.cohortId = :cohortId")
    int deleteByPeriodAndCohort(@Param("year") int year, @Param("month") int month,
                                @Param("cohortId") UUID cohortId);

    /** Removes a student from every run report, e.g. when the student is deleted. */
    @Modifying
    @Query("delete from StipendRunIssue issue where issue.studentId = :studentId")
    int deleteByStudentId(@Param("studentId") UUID studentId);

    List<StipendRunIssue> findByPeriodYearAndPeriodMonthOrderByTypeAscIssueDateAscStudentNameAsc(int year, int month);

    /** (year, month) of every month whose report holds an issue of one of these types for the cohort. */
    @Query("select distinct issue.periodYear, issue.periodMonth from StipendRunIssue issue "
            + "where issue.cohortId = :cohortId and issue.type in :types")
    List<Object[]> findPeriodsWithIssues(@Param("cohortId") UUID cohortId,
                                         @Param("types") Collection<StipendRunIssueType> types);
}
