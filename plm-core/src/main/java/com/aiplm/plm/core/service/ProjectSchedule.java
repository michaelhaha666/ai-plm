package com.aiplm.plm.core.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Schedule arithmetic for tasks with finish-to-start dependencies (critical path method). Dates are
 * calendar days and include the last day. This class knows nothing of the database.
 */
public final class ProjectSchedule {

    /** @param start planned first day, or null for a task that has not been scheduled */
    public record Task(long id, LocalDate start, LocalDate end) {
        long days() {
            return start == null || end == null ? 1 : ChronoUnit.DAYS.between(start, end) + 1;
        }
    }

    /** @param lag days between the end of the first task and the start of the second */
    public record Dep(long before, long after, int lag) {
    }

    /**
     * @param start    earliest possible first day: not before the planned one, and after all predecessors
     * @param slack    days the task can slip without moving the end of the project
     * @param critical slack is zero, so a delay of this task delays the project
     * @param conflict the plan starts before a predecessor is finished
     */
    public record Slot(LocalDate start, LocalDate end, long slack, boolean critical, boolean conflict) {
    }

    private ProjectSchedule() {
    }

    /**
     * Tasks in an order in which every task follows its predecessors.
     *
     * @return null when the dependencies form a cycle
     */
    public static List<Long> order(Collection<Long> ids, List<Dep> deps) {
        Map<Long, Integer> open = new LinkedHashMap<>();
        ids.forEach(id -> open.put(id, 0));
        Map<Long, List<Long>> next = new HashMap<>();
        for (Dep d : deps) {
            if (open.containsKey(d.before()) && open.containsKey(d.after())) {
                next.computeIfAbsent(d.before(), k -> new ArrayList<>()).add(d.after());
                open.merge(d.after(), 1, Integer::sum);
            }
        }
        Deque<Long> ready = new ArrayDeque<>();
        open.forEach((id, n) -> {
            if (n == 0) {
                ready.add(id);
            }
        });
        List<Long> out = new ArrayList<>();
        while (!ready.isEmpty()) {
            Long id = ready.poll();
            out.add(id);
            for (Long n : next.getOrDefault(id, List.of())) {
                if (open.merge(n, -1, Integer::sum) == 0) {
                    ready.add(n);
                }
            }
        }
        return out.size() == open.size() ? out : null;
    }

    /** Slots of all tasks that have dates or a dated predecessor; the others are left out. */
    public static Map<Long, Slot> compute(List<Task> tasks, List<Dep> deps) {
        Map<Long, Task> byId = new LinkedHashMap<>();
        tasks.forEach(t -> byId.put(t.id(), t));
        List<Long> order = order(byId.keySet(), deps);
        if (order == null) {
            throw new IllegalArgumentException("Dependencies form a cycle");
        }
        Map<Long, LocalDate> start = new HashMap<>();
        Map<Long, LocalDate> end = new HashMap<>();
        LocalDate last = null;
        for (Long id : order) {
            Task t = byId.get(id);
            LocalDate s = t.start() == null ? t.end() : t.start();
            for (Dep d : deps) {
                if (d.after() == id && end.get(d.before()) != null) {
                    LocalDate earliest = end.get(d.before()).plusDays(1L + d.lag());
                    s = s == null || s.isBefore(earliest) ? earliest : s;
                }
            }
            if (s != null) {
                start.put(id, s);
                end.put(id, s.plusDays(t.days() - 1));
                last = last == null || end.get(id).isAfter(last) ? end.get(id) : last;
            }
        }
        Map<Long, LocalDate> latest = new HashMap<>();
        for (int i = order.size() - 1; i >= 0; i--) {
            Long id = order.get(i);
            LocalDate l = last;
            for (Dep d : deps) {
                if (d.before() == id && latest.get(d.after()) != null) {
                    LocalDate limit = latest.get(d.after()).minusDays(byId.get(d.after()).days() + d.lag());
                    l = limit.isBefore(l) ? limit : l;
                }
            }
            if (end.containsKey(id)) {
                latest.put(id, l);
            }
        }
        Map<Long, Slot> out = new LinkedHashMap<>();
        for (Long id : order) {
            if (end.containsKey(id)) {
                long slack = ChronoUnit.DAYS.between(end.get(id), latest.get(id));
                LocalDate planned = byId.get(id).start();
                out.put(id, new Slot(start.get(id), end.get(id), slack, slack == 0,
                        planned != null && planned.isBefore(start.get(id))));
            }
        }
        return out;
    }
}
