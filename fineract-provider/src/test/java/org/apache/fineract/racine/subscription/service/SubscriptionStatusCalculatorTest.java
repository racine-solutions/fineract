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
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.PaidPeriod;
import org.apache.fineract.racine.subscription.domain.SubscriptionLevel;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SubscriptionStatusCalculatorTest {

    private static PaidPeriod paid(final String start, final String end, final SubscriptionPlan plan) {
        return new PaidPeriod(LocalDate.parse(start), LocalDate.parse(end), plan);
    }

    private static SubscriptionStatusData annual(final String today, final ExpiryAction action, final int graceDays) {
        return SubscriptionStatusCalculator.calculate(List.of(paid("2026-01-15", "2027-01-14", SubscriptionPlan.ANNUALLY)), action,
                graceDays, LocalDate.parse(today), null);
    }

    @ParameterizedTest
    @CsvSource({ "2026-12-15, 31, OK", "2026-12-16, 30, NOTICE", "2027-01-01, 14, WARNING", "2027-01-08, 7, CRITICAL",
            "2027-01-14, 1, CRITICAL", "2027-01-15, 0, EXPIRED" })
    void annualLevelsFollowTheDaysLeft(final String today, final long daysLeft, final SubscriptionLevel level) {
        final SubscriptionStatusData status = annual(today, ExpiryAction.BLOCK_ALL, 0);
        assertThat(status.daysLeft()).isEqualTo(daysLeft);
        assertThat(status.level()).isEqualTo(level);
        assertThat(status.dueDate()).isEqualTo("2027-01-15");
        assertThat(status.isRestricted()).isEqualTo(level == SubscriptionLevel.EXPIRED);
    }

    @Test
    void graceKeepsEverythingWorkingUntilItEnds() {
        assertThat(annual("2027-01-15", ExpiryAction.READ_ONLY, 7).level()).isEqualTo(SubscriptionLevel.GRACE);
        final SubscriptionStatusData lastDay = annual("2027-01-21", ExpiryAction.READ_ONLY, 7);
        assertThat(lastDay.level()).isEqualTo(SubscriptionLevel.GRACE);
        assertThat(lastDay.graceEndsOn()).isEqualTo("2027-01-21");
        assertThat(lastDay.restrictedFrom()).isEqualTo("2027-01-22");
        final SubscriptionStatusData after = annual("2027-01-22", ExpiryAction.READ_ONLY, 7);
        assertThat(after.isRestricted()).isTrue();
        assertThat(after.onExpiry()).isEqualTo(ExpiryAction.READ_ONLY);
    }

    @Test
    void monthlyPlansWarnAWeekOut() {
        final List<PaidPeriod> monthly = List.of(paid("2027-01-01", "2027-01-31", SubscriptionPlan.MONTHLY));
        assertThat(level(monthly, "2027-01-20")).isEqualTo(SubscriptionLevel.OK);
        assertThat(level(monthly, "2027-01-25")).isEqualTo(SubscriptionLevel.WARNING);
        assertThat(level(monthly, "2027-01-29")).isEqualTo(SubscriptionLevel.CRITICAL);
    }

    @Test
    void backToBackPaymentsMakeOnePeriodAndAGapBreaksIt() {
        final List<PaidPeriod> renewed = List.of(paid("2027-01-15", "2028-01-14", SubscriptionPlan.ANNUALLY),
                paid("2026-01-15", "2027-01-14", SubscriptionPlan.ANNUALLY));
        final SubscriptionStatusData status = SubscriptionStatusCalculator.calculate(renewed, ExpiryAction.BLOCK_ALL, 0,
                LocalDate.parse("2027-01-03"), null);
        assertThat(status.coveredFrom()).isEqualTo("2026-01-15");
        assertThat(status.coveredUntil()).isEqualTo("2028-01-14");

        final List<PaidPeriod> gap = List.of(paid("2026-01-15", "2027-01-14", SubscriptionPlan.ANNUALLY),
                paid("2027-03-01", "2028-02-29", SubscriptionPlan.ANNUALLY));
        assertThat(level(gap, "2027-02-01")).isEqualTo(SubscriptionLevel.EXPIRED);
    }

    @Test
    void noPaymentsIsUnknownSoNothingIsBlocked() {
        final SubscriptionStatusData status = SubscriptionStatusCalculator.calculate(List.of(), ExpiryAction.BLOCK_ALL, 0,
                LocalDate.parse("2027-01-01"), null);
        assertThat(status.level()).isEqualTo(SubscriptionLevel.UNKNOWN);
        assertThat(status.isRestricted()).isFalse();
    }

    private static SubscriptionLevel level(final List<PaidPeriod> periods, final String today) {
        return SubscriptionStatusCalculator.calculate(periods, ExpiryAction.BLOCK_ALL, 0, LocalDate.parse(today), null).level();
    }
}
