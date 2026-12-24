package com.stipend.service.Model;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.*;

import java.time.LocalDate;
import java.util.UUID;

/** A student left this group on this day for the next one (the next move's group, or their current group). */
@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class GroupMove {

    @Column(name = "from_group_id", nullable = false)
    private UUID fromGroupId;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd")
    @Column(name = "moved_on", nullable = false)
    private LocalDate movedOn;
}
