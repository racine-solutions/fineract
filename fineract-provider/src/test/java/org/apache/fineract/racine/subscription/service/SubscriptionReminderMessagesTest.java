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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.apache.fineract.racine.subscription.data.SubscriptionDetailsData;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.PaidPeriod;
import org.apache.fineract.racine.subscription.domain.ReminderKind;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;
import org.junit.jupiter.api.Test;

class SubscriptionReminderMessagesTest {

    private static final SubscriptionDetailsData.Renewal RENEWAL = new SubscriptionDetailsData.Renewal(new BigDecimal("6000000"), "UGX",
            "MTN MoMo merchant 123456", "Racine accounts", "accounts@racine.example", "0700 000 000");

    private static SubscriptionReminderMessages.Context context(final String today, final ExpiryAction action, final int graceDays,
            final SubscriptionDetailsData.Payment payment) {
        final SubscriptionStatusData status = SubscriptionStatusCalculator.calculate(
                List.of(new PaidPeriod(LocalDate.parse("2026-01-15"), LocalDate.parse("2027-01-14"), SubscriptionPlan.ANNUALLY)), action,
                graceDays, LocalDate.parse(today), null);
        return new SubscriptionReminderMessages.Context("Example Sacco", status, RENEWAL, payment, List.of("Jane Namuli", "Peter Okello"),
                LocalDate.parse(today));
    }

    @Test
    void reminderSmsGivesTheDateTheAmountAndHelp() {
        final String sms = SubscriptionReminderMessages.sms(ReminderKind.DUE_9, context("2027-01-06", ExpiryAction.BLOCK_ALL, 0, null));
        assertThat(sms).isEqualTo(
                "RacinePay: Example Sacco subscription is due on 15 Jan 2027, in 9 days. Pay UGX 6,000,000 to keep access. Help: 0700 000 000");
        assertThat(sms.length()).isLessThanOrEqualTo(160);
    }

    @Test
    void dueDateSmsFollowsTheExpirySetting() {
        assertThat(SubscriptionReminderMessages.sms(ReminderKind.DUE_DATE, context("2027-01-15", ExpiryAction.READ_ONLY, 7, null)))
                .contains("Pay UGX 6,000,000 by 21 Jan 2027 to avoid read-only mode");
        assertThat(SubscriptionReminderMessages.sms(ReminderKind.DUE_DATE, context("2027-01-15", ExpiryAction.BLOCK_ALL, 0, null)))
                .contains("Sign-in is paused until UGX 6,000,000 is paid");
        assertThat(SubscriptionReminderMessages.sms(ReminderKind.GRACE_END, context("2027-01-22", ExpiryAction.READ_ONLY, 7, null)))
                .contains("grace period has ended. RacinePay is now read-only");
    }

    @Test
    void confirmationStatesThePeriodAndTheNextDueDate() {
        final SubscriptionDetailsData.Payment payment = new SubscriptionDetailsData.Payment("RCP-2027-0001", new BigDecimal("6000000"),
                "UGX", LocalDate.parse("2027-01-10"), LocalDate.parse("2027-01-15"), LocalDate.parse("2028-01-14"), "ANNUALLY",
                "MOBILE_MONEY", "Jane Namuli", new BigDecimal("6000000"), BigDecimal.ZERO, BigDecimal.ZERO);
        final SubscriptionReminderMessages.Context c = context("2027-01-10", ExpiryAction.BLOCK_ALL, 0, payment);
        assertThat(SubscriptionReminderMessages.sms(ReminderKind.NEW_SUBSCRIPTION, c)).isEqualTo(
                "RacinePay: UGX 6,000,000 received for Example Sacco. Covered 15 Jan 2027 to 14 Jan 2028. Next payment due 15 Jan 2028.");
        final SubscriptionReminderMessages.Email email = SubscriptionReminderMessages.email(ReminderKind.NEW_SUBSCRIPTION, c);
        assertThat(email.subject()).isEqualTo("Payment received: RacinePay covered until 14 Jan 2028");
        assertThat(email.html()).contains("<strong>15 Jan 2028</strong>").contains("Dear Jane Namuli and Peter Okello,");
    }

    @Test
    void confirmationOfAPartPaymentStatesTheBalance() {
        final SubscriptionDetailsData.Payment payment = new SubscriptionDetailsData.Payment("RCP-2027-0002", new BigDecimal("1000000"),
                "UGX", LocalDate.parse("2027-01-10"), LocalDate.parse("2027-01-15"), LocalDate.parse("2028-01-14"), "ANNUALLY",
                "MOBILE_MONEY", "Jane Namuli", new BigDecimal("2200000"), BigDecimal.ZERO, new BigDecimal("1200000"));
        final SubscriptionReminderMessages.Context c = context("2027-01-10", ExpiryAction.BLOCK_ALL, 0, payment);
        assertThat(SubscriptionReminderMessages.sms(ReminderKind.NEW_SUBSCRIPTION, c)).isEqualTo(
                "RacinePay: UGX 1,000,000 received for Example Sacco. Covered 15 Jan 2027 to 14 Jan 2028. Balance UGX 1,200,000 still due.");
        final String html = SubscriptionReminderMessages.email(ReminderKind.NEW_SUBSCRIPTION, c).html();
        assertThat(html).contains("A balance of <strong>UGX 1,200,000</strong> is still due").contains("Subscription price")
                .contains("UGX 2,200,000").contains("Balance due");
    }

    @Test
    void reminderEmailCountsDaysFromTodayWhenSentLate() {
        final SubscriptionReminderMessages.Email email = SubscriptionReminderMessages.email(ReminderKind.DUE_9,
                context("2027-01-08", ExpiryAction.READ_ONLY, 7, null));
        assertThat(email.subject()).isEqualTo("Action needed: RacinePay subscription due in 7 days");
        assertThat(email.html()).contains("everything keeps working until 21 Jan 2027").contains("MTN MoMo merchant 123456")
                .contains("accounts@racine.example");
    }

    @Test
    void emailEscapesWhatTheBackOfficeSent() {
        final SubscriptionReminderMessages.Context c = new SubscriptionReminderMessages.Context("A&B <Sacco>",
                context("2027-01-06", ExpiryAction.BLOCK_ALL, 0, null).status(), RENEWAL, null, List.of("<script>"),
                LocalDate.parse("2027-01-06"));
        final String html = SubscriptionReminderMessages.email(ReminderKind.DUE_9, c).html();
        assertThat(html).doesNotContain("<script>").doesNotContain("<Sacco>").contains("A&amp;B &lt;Sacco&gt;");
    }

    @Test
    void sharedNumbersGetOneSmsAndEmailsAreNotRepeated() {
        final List<SubscriptionDetailsData.Contact> contacts = List.of(
                new SubscriptionDetailsData.Contact("PRIMARY", "Jane", "Jane@Example-Sacco.ug", "0785154434"),
                new SubscriptionDetailsData.Contact("SECONDARY", "Peter", "jane@example-sacco.ug", "+256 785 154434"),
                new SubscriptionDetailsData.Contact("OTHER", "Ann", "ann@example-sacco.ug", "0700000000"));
        assertThat(SubscriptionReminderService.distinctNumbers(contacts, "256")).containsExactly("256785154434", "256700000000");
        assertThat(SubscriptionReminderService.distinctEmails(contacts)).containsExactly("Jane@Example-Sacco.ug", "ann@example-sacco.ug");
    }
}
