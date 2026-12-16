package com.stipend.service.Enum;

public enum StudentStatus {
    ACTIVE,
    DROPPED_OUT,
    /** Deleted in the attendance service: never paid again, unapproved stipends cancelled. */
    DELETED
}
