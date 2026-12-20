/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.racine.subscription.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ReminderKind;
import org.apache.fineract.racine.subscription.domain.SubscriptionLevel;

/**
 * Works out which reminder is due today for the current due date. Pure, so it can be tested without a database.
 */
public final class SubscriptionReminderSchedule {

    /**
     * A reminder missed because the job didn't run (server down, job paused) is still sent this many days late, then
     * dropped: a "30 days left" message is no use a week later.
     */
    static final int CATCH_UP_DAYS = 2;

    /**
     * One reminder in the schedule.
     *
     * @param key
     *            identifies this reminder for this due date, so it is sent once, e.g. DUE_9:2027-01-15
     */
    public record Planned(ReminderKind kind, LocalDate sendOn, LocalDate dueDate, String key) {
    }

    private SubscriptionReminderSchedule() {}

    /** Reminders ahead of the due date start no sooner than this many days into the period paid for. */
    static final int QUIET_DAYS_AFTER_PAYMENT = 7;

    /**
     * Every reminder for the status's due date, in date order. Reminders ahead of the due date that would fall in the
     * first week of the period paid for are left out: a monthly plan doesn't get "30 days left" the day after paying.
     */
    public static List<Planned> plan(final SubscriptionStatusData status, final LocalDate periodStart) {
        final List<Planned> plan = new ArrayList<>();
        if (status == null || status.level() == SubscriptionLevel.UNKNOWN || status.dueDate() == null) {
            return plan;
        }
        final LocalDate due = status.dueDate();
        for (ReminderKind kind : ReminderKind.values()) {
            if (kind.isAhead()) {
                final LocalDate sendOn = due.minusDays(kind.daysBefore());
                if (periodStart == null || !sendOn.isBefore(periodStart.plusDays(QUIET_DAYS_AFTER_PAYMENT))) {
                    plan.add(planned(kind, sendOn, due));
                }
            }
        }
        plan.add(planned(ReminderKind.DUE_DATE, due, due));
        if (status.graceDays() > 0 && status.restrictedFrom() != null) {
            plan.add(planned(ReminderKind.GRACE_END, status.restrictedFrom(), due));
        }
        plan.sort(Comparator.comparing(Planned::sendOn));
        return plan;
    }

    /** The reminder to send today: the latest one whose day has come, if that was at most two days ago. */
    public static Optional<Planned> dueToday(final SubscriptionStatusData status, final LocalDate periodStart, final LocalDate today) {
        return plan(status, periodStart).stream().filter(p -> !p.sendOn().isAfter(today))
                .filter(p -> ChronoUnit.DAYS.between(p.sendOn(), today) <= CATCH_UP_DAYS).reduce((first, second) -> second);
    }

    /** Reminders still to come, for the Subscription page. */
    public static List<Planned> upcoming(final SubscriptionStatusData status, final LocalDate periodStart, final LocalDate today) {
        return plan(status, periodStart).stream().filter(p -> p.sendOn().isAfter(today)).toList();
    }

    private static Planned planned(final ReminderKind kind, final LocalDate sendOn, final LocalDate due) {
        return new Planned(kind, sendOn, due, kind.name() + ":" + due);
    }
}
