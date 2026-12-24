package com.stipend.service.attendance;

import com.stipend.service.Model.GroupMove;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

/**
 * The class days a student answers for when they have changed group: each group's days only
 * while the student was in it. Neither group's register is charged for the day of the move
 * itself, because it may have been taken before or after they moved; a record they do have on
 * that day still counts.
 * <p>
 * The attendance service has the same rule ({@code GroupClassDays}); keep them identical.
 */
public final class GroupClassDays {

    private GroupClassDays() {
    }

    /** Class day -> the group that met, for one student. */
    public static SortedMap<LocalDate, UUID> of(UUID currentGroup, List<GroupMove> moves,
                                                Function<UUID, ? extends Collection<LocalDate>> daysOfGroup) {
        SortedMap<LocalDate, UUID> days = new TreeMap<>();
        LocalDate after = null;
        for (GroupMove move : inOrder(moves)) {
            add(days, move.getFromGroupId(), after, move.getMovedOn(), daysOfGroup);
            after = move.getMovedOn();
        }
        if (currentGroup != null) {
            add(days, currentGroup, after, null, daysOfGroup);
        }
        return days;
    }

    /** The group the student was in on a day; on the day of a move, the group they moved to. */
    public static UUID groupOn(UUID currentGroup, List<GroupMove> moves, LocalDate day) {
        for (GroupMove move : inOrder(moves)) {
            if (day.isBefore(move.getMovedOn())) return move.getFromGroupId();
        }
        return currentGroup;
    }

    private static void add(SortedMap<LocalDate, UUID> days, UUID group, LocalDate after, LocalDate before,
                            Function<UUID, ? extends Collection<LocalDate>> daysOfGroup) {
        for (LocalDate day : daysOfGroup.apply(group)) {
            if ((after == null || day.isAfter(after)) && (before == null || day.isBefore(before))) {
                days.put(day, group);
            }
        }
    }

    private static List<GroupMove> inOrder(List<GroupMove> moves) {
        return moves == null ? List.of()
                : moves.stream().sorted(Comparator.comparing(GroupMove::getMovedOn)).toList();
    }
}
