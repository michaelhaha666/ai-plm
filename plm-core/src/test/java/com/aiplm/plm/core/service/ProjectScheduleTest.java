package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.ProjectTask;
import com.aiplm.plm.core.service.ProjectSchedule.Dep;
import com.aiplm.plm.core.service.ProjectSchedule.Slot;
import com.aiplm.plm.core.service.ProjectSchedule.Task;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectScheduleTest {

    private static final LocalDate D1 = LocalDate.of(2026, 3, 2);

    private static Task task(long id, int from, int days) {
        return new Task(id, D1.plusDays(from), D1.plusDays(from + days - 1L));
    }

    /** 1 (5 days) and 2 (2 days) both lead to 3. */
    @Test
    void criticalPathAndSlack() {
        Map<Long, Slot> s = ProjectSchedule.compute(List.of(task(1, 0, 5), task(2, 0, 2), task(3, 5, 3)),
                List.of(new Dep(1, 3, 0), new Dep(2, 3, 0)));
        assertTrue(s.get(1L).critical());
        assertTrue(s.get(3L).critical());
        assertFalse(s.get(2L).critical());
        assertEquals(3, s.get(2L).slack());
        assertFalse(s.get(3L).conflict());
    }

    @Test
    void successorMovesBehindItsPredecessorAndTheLag() {
        Slot s = ProjectSchedule.compute(List.of(task(1, 0, 5), task(2, 1, 2)), List.of(new Dep(1, 2, 2))).get(2L);
        assertEquals(D1.plusDays(7), s.start());
        assertEquals(D1.plusDays(8), s.end());
        assertTrue(s.conflict());
    }

    @Test
    void cycles() {
        List<Dep> deps = List.of(new Dep(1, 2, 0), new Dep(2, 1, 0));
        assertNull(ProjectSchedule.order(List.of(1L, 2L), deps));
        assertThrows(IllegalArgumentException.class, () -> ProjectSchedule.compute(List.of(task(1, 0, 1), task(2, 1, 1)), deps));
    }

    private static ProjectTask work(String type, String state, int progress, int hours, LocalDate end) {
        ProjectTask t = new ProjectTask();
        t.setId((long) (progress * 1000 + hours));
        t.setName(type);
        t.setTaskType(type);
        t.setStateCode(state);
        t.setProgress(progress);
        t.setPlanHours(BigDecimal.valueOf(hours));
        t.setPlanEnd(end);
        return t;
    }

    @Test
    void progressIsWeightedByHoursAndRoundedDown() {
        assertEquals(25, ProjectService.progress(List.of(work("TASK", "DONE", 100, 10, null), work("TASK", "TODO", 0, 30, null),
                work("TASK", "CANCELLED", 0, 500, null))));
        assertEquals(99, ProjectService.progress(List.of(work("TASK", "DONE", 100, 999, null), work("TASK", "DOING", 99, 1, null))));
        assertEquals(0, ProjectService.progress(List.of()));
    }

    @Test
    void light() {
        LocalDate end = D1.plusDays(30);
        assertEquals("GREEN", ProjectService.light(end, List.of(work("TASK", "DOING", 10, 1, D1.plusDays(9))), Map.of(), D1)[0]);
        assertEquals("YELLOW", ProjectService.light(end, List.of(work("TASK", "DOING", 10, 1, D1.plusDays(2))), Map.of(), D1)[0]);
        assertEquals("YELLOW", ProjectService.light(end, List.of(work("TASK", "DOING", 10, 1, D1.minusDays(1))), Map.of(), D1)[0]);
        assertEquals("RED", ProjectService.light(end, List.of(work("MILESTONE", "TODO", 0, 0, D1.minusDays(1))), Map.of(), D1)[0]);
        assertEquals("RED", ProjectService.light(D1.minusDays(1), List.of(), Map.of(), D1)[0]);
        assertEquals("GREEN", ProjectService.light(end, List.of(work("TASK", "DONE", 100, 1, D1.minusDays(1))), Map.of(), D1)[0]);
    }
}
