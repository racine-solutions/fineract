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

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.PaidPeriod;
import org.apache.fineract.racine.subscription.domain.ReminderKind;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SubscriptionReminderScheduleTest {

    private static final LocalDate START = LocalDate.parse("2026-01-15");

    private static SubscriptionStatusData annual(final String today, final ExpiryAction action, final int graceDays) {
        return SubscriptionStatusCalculator.calculate(
                List.of(new PaidPeriod(START, LocalDate.parse("2027-01-14"), SubscriptionPlan.ANNUALLY)), action, graceDays,
                LocalDate.parse(today), null);
    }

    private static Optional<ReminderKind> dueOn(final String today, final int graceDays) {
        return SubscriptionReminderSchedule.dueToday(annual(today, ExpiryAction.BLOCK_ALL, graceDays), START, LocalDate.parse(today))
                .map(SubscriptionReminderSchedule.Planned::kind);
    }

    @Test
    void plansThirtyDaysAheadThenWeeklyThenTheDueDate() {
        final List<String> plan = SubscriptionReminderSchedule.plan(annual("2026-12-01", ExpiryAction.BLOCK_ALL, 0), START).stream()
                .map(p -> p.kind() + "@" + p.sendOn()).toList();
        assertThat(plan).containsExactly("DUE_30@2026-12-16", "DUE_23@2026-12-23", "DUE_16@2026-12-30", "DUE_9@2027-01-06",
                "DUE_2@2027-01-13", "DUE_DATE@2027-01-15");
    }

    @Test
    void addsOneMoreTheDayGraceEnds() {
        final List<SubscriptionReminderSchedule.Planned> plan = SubscriptionReminderSchedule
                .plan(annual("2026-12-01", ExpiryAction.READ_ONLY, 7), START);
        assertThat(plan.get(plan.size() - 1).kind()).isEqualTo(ReminderKind.GRACE_END);
        assertThat(plan.get(plan.size() - 1).sendOn()).isEqualTo("2027-01-22");
        assertThat(plan.get(plan.size() - 1).key()).isEqualTo("GRACE_END:2027-01-15");
    }

    @ParameterizedTest
    @CsvSource({ "2026-12-15, ", "2026-12-16, DUE_30", "2026-12-18, DUE_30", "2026-12-19, ", "2026-12-23, DUE_23", "2027-01-13, DUE_2",
            "2027-01-15, DUE_DATE", "2027-01-17, DUE_DATE", "2027-01-18, " })
    void sendsTheLatestReminderOnItsDayOrUpToTwoDaysLate(final String today, final ReminderKind expected) {
        assertThat(dueOn(today, 0)).isEqualTo(Optional.ofNullable(expected));
    }

    @Test
    void sendsTheGraceEndMessageOnlyWithGrace() {
        assertThat(dueOn("2027-01-22", 7)).contains(ReminderKind.GRACE_END);
        assertThat(dueOn("2027-01-22", 0)).isEmpty();
    }

    @Test
    void aMonthlyPlanSkipsRemindersBeforeItsPeriodStarts() {
        final LocalDate start = LocalDate.parse("2026-12-01");
        final SubscriptionStatusData monthly = SubscriptionStatusCalculator.calculate(
                List.of(new PaidPeriod(start, LocalDate.parse("2026-12-31"), SubscriptionPlan.MONTHLY)), ExpiryAction.BLOCK_ALL, 0,
                LocalDate.parse("2026-12-05"), null);
        assertThat(SubscriptionReminderSchedule.plan(monthly, start).stream().map(SubscriptionReminderSchedule.Planned::kind))
                .containsExactly(ReminderKind.DUE_23, ReminderKind.DUE_16, ReminderKind.DUE_9, ReminderKind.DUE_2, ReminderKind.DUE_DATE);
    }

    @Test
    void nothingIsPlannedBeforeAnySubscriptionArrives() {
        assertThat(SubscriptionReminderSchedule.plan(SubscriptionStatusData.unknown(ExpiryAction.BLOCK_ALL, 0, null), null)).isEmpty();
    }

    @Test
    void listsTheRemindersStillToCome() {
        assertThat(
                SubscriptionReminderSchedule.upcoming(annual("2027-01-06", ExpiryAction.BLOCK_ALL, 0), START, LocalDate.parse("2027-01-06"))
                        .stream().map(SubscriptionReminderSchedule.Planned::kind))
                .containsExactly(ReminderKind.DUE_2, ReminderKind.DUE_DATE);
    }
}
