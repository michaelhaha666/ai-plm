package com.aiplm.plm.core.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** A module that has work for people. The workbench collects the items of all sources. */
public interface TodoSource {

    /** Something a person has to do or, for {@link #submitted}, is waiting for. */
    String GROUP_APPROVAL = "APPROVAL";
    String GROUP_TASK = "TASK";
    String GROUP_CONFIRM = "CONFIRM";

    /**
     * @param group APPROVAL = needs a decision, TASK = work to do, CONFIRM = needs an acknowledgement
     * @param kind  what it is, as shown to people
     * @param link  address of the page inside the application
     */
    record Todo(String group, String kind, String code, String title, String hint, LocalDate dueDate,
                LocalDateTime since, String link) {
    }

    /** Open items for the user. */
    List<Todo> todos(long userId);

    /** Items the user has handed in and that wait for someone else. */
    default List<Todo> submitted(long userId) {
        return List.of();
    }
}
