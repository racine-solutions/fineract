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
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.PaidPeriod;
import org.apache.fineract.racine.subscription.domain.SubscriptionLevel;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;

/**
 * Turns the tenant's active payments and expiry settings into its status on a given day. Pure logic, unit tested on
 * fixed dates. The BackOffice applies the same rules (its SubscriptionStatusCalculator) so both screens agree.
 */
public final class SubscriptionStatusCalculator {

    /** Days before the due date at which annual plans turn blue, amber and red. */
    static final int ANNUAL_NOTICE_DAYS = 30;
    static final int ANNUAL_WARNING_DAYS = 14;
    static final int ANNUAL_CRITICAL_DAYS = 7;
    /** A monthly plan would always be inside 30 days, so it starts at amber a week out. */
    static final int MONTHLY_WARNING_DAYS = 7;
    static final int MONTHLY_CRITICAL_DAYS = 3;

    private SubscriptionStatusCalculator() {}

    public static SubscriptionStatusData calculate(final List<PaidPeriod> activePeriods, final ExpiryAction onExpiry, final int graceDays,
            final LocalDate today, final String lastSyncedAt) {
        final Optional<PaidPeriod> current = currentRun(activePeriods, today);
        if (current.isEmpty()) {
            return SubscriptionStatusData.unknown(onExpiry, graceDays, lastSyncedAt);
        }
        final PaidPeriod run = current.get();
        final LocalDate dueDate = run.end().plusDays(1);
        final long daysLeft = ChronoUnit.DAYS.between(today, dueDate);
        final LocalDate graceEndsOn = graceDays > 0 ? dueDate.plusDays(graceDays - 1L) : null;
        final LocalDate restrictedFrom = dueDate.plusDays(graceDays);

        final SubscriptionLevel level;
        if (daysLeft > 0) {
            level = levelBeforeDue(run.plan(), daysLeft);
        } else {
            level = today.isBefore(restrictedFrom) ? SubscriptionLevel.GRACE : SubscriptionLevel.EXPIRED;
        }
        return new SubscriptionStatusData(level, run.plan(), run.start(), run.end(), dueDate, daysLeft, onExpiry, graceDays, graceEndsOn,
                restrictedFrom, lastSyncedAt, null);
    }

    static SubscriptionLevel levelBeforeDue(final SubscriptionPlan plan, final long daysLeft) {
        if (plan == SubscriptionPlan.MONTHLY) {
            if (daysLeft <= MONTHLY_CRITICAL_DAYS) {
                return SubscriptionLevel.CRITICAL;
            }
            return daysLeft <= MONTHLY_WARNING_DAYS ? SubscriptionLevel.WARNING : SubscriptionLevel.OK;
        }
        if (daysLeft <= ANNUAL_CRITICAL_DAYS) {
            return SubscriptionLevel.CRITICAL;
        }
        if (daysLeft <= ANNUAL_WARNING_DAYS) {
            return SubscriptionLevel.WARNING;
        }
        return daysLeft <= ANNUAL_NOTICE_DAYS ? SubscriptionLevel.NOTICE : SubscriptionLevel.OK;
    }

    /**
     * Merges back-to-back periods into unbroken runs and returns the run that matters today: the one covering today, or
     * else the latest one that has already started. A run that only starts in the future doesn't cover today. The run's
     * plan is the plan of its last payment.
     */
    static Optional<PaidPeriod> currentRun(final List<PaidPeriod> periods, final LocalDate today) {
        final List<PaidPeriod> sorted = periods.stream().sorted(Comparator.comparing(PaidPeriod::start)).toList();
        final List<PaidPeriod> runs = new ArrayList<>();
        for (PaidPeriod p : sorted) {
            final PaidPeriod last = runs.isEmpty() ? null : runs.get(runs.size() - 1);
            if (last != null && !p.start().isAfter(last.end().plusDays(1))) {
                if (p.end().isAfter(last.end())) {
                    runs.set(runs.size() - 1, new PaidPeriod(last.start(), p.end(), p.plan()));
                }
            } else {
                runs.add(p);
            }
        }
        return runs.stream().filter(r -> !r.start().isAfter(today)).reduce((first, second) -> second);
    }
}
