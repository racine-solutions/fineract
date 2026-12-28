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
package org.apache.fineract.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.notification.domain.SmsNotificationAccount;
import org.apache.fineract.notification.domain.SmsNotificationAccountRepository;
import org.apache.fineract.notification.domain.SmsNotificationAccountTransaction;
import org.apache.fineract.notification.domain.SmsNotificationAccountTransactionRepository;
import org.apache.fineract.useradministration.domain.AppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SmsAccountCreditWritePlatformServiceImplTest {

    private final SmsNotificationAccountRepository accounts = mock(SmsNotificationAccountRepository.class);
    private final SmsNotificationAccountTransactionRepository transactions = mock(SmsNotificationAccountTransactionRepository.class);
    private final PlatformSecurityContext context = mock(PlatformSecurityContext.class);
    private final SmsAccountCreditWritePlatformServiceImpl service = new SmsAccountCreditWritePlatformServiceImpl(accounts, transactions,
            context);

    private SmsNotificationAccount account;
    private SmsNotificationAccountTransaction topUp;

    @BeforeEach
    void setUp() {
        // 1,000 units credited for UGX 50,000 at UGX 50; 300 of them already sent
        account = new SmsNotificationAccount().setTotalPaymentAmount(new BigDecimal("50000")).setSmsTotalCredit(1000)
                .setSmsTotalBalance(700).setIsActive(true);
        topUp = new SmsNotificationAccountTransaction().setAmount(new BigDecimal("50000")).setSmsCost(new BigDecimal("50"))
                .setSmsCredit(1000).setPreviousBalance(0).setNote("Promised by Friday");
        when(accounts.findById(1L)).thenReturn(Optional.of(account));
        when(accounts.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(transactions.findById(5L)).thenReturn(Optional.of(topUp));
        final AppUser user = mock(AppUser.class);
        when(user.getId()).thenReturn(9L);
        when(context.authenticatedUser()).thenReturn(user);
    }

    @Test
    void correctingTheAmountAppliesOnlyTheDifference() {
        service.updateCredit(5L, command(new BigDecimal("30000"), null, null));

        assertThat(topUp.getAmount()).isEqualByComparingTo("30000");
        assertThat(topUp.getSmsCredit()).isEqualTo(600);
        assertThat(account.getSmsTotalBalance()).isEqualTo(300);
        assertThat(account.getSmsTotalCredit()).isEqualTo(600);
        assertThat(account.getTotalPaymentAmount()).isEqualByComparingTo("30000");
        assertThat(topUp.getNote()).isEqualTo("Promised by Friday");
    }

    @Test
    void correctingTheSmsCostRecountsTheUnits() {
        service.updateCredit(5L, command(null, new BigDecimal("40"), "Paid in cash"));

        assertThat(topUp.getSmsCredit()).isEqualTo(1250);
        assertThat(account.getSmsTotalBalance()).isEqualTo(950);
        assertThat(account.getTotalPaymentAmount()).isEqualByComparingTo("50000");
        assertThat(topUp.getNote()).isEqualTo("Paid in cash");
    }

    @Test
    void reversingTakesTheUnitsOffAndMayLeaveTheBalanceBelowZero() {
        service.reverseCredit(5L, reverse("Payment never came"));

        assertThat(topUp.isReversed()).isTrue();
        assertThat(topUp.getReversalReason()).isEqualTo("Payment never came");
        assertThat(topUp.getReversedBy()).isEqualTo(9L);
        assertThat(topUp.getReversedOnUtc()).isNotNull();
        assertThat(account.getSmsTotalBalance()).isEqualTo(-300);
        assertThat(account.getSmsTotalCredit()).isZero();
        assertThat(account.getTotalPaymentAmount()).isEqualByComparingTo("0");
    }

    @Test
    void aReversalNeedsAReason() {
        assertThatThrownBy(() -> service.reverseCredit(5L, reverse("  "))).isInstanceOf(PlatformApiDataValidationException.class);
        assertThat(topUp.isReversed()).isFalse();
        verify(accounts, never()).saveAndFlush(any());
    }

    @Test
    void aReversedTopUpCantBeChangedOrReversedAgain() {
        service.reverseCredit(5L, reverse("Payment never came"));
        assertThatThrownBy(() -> service.reverseCredit(5L, reverse("again"))).isInstanceOf(PlatformApiDataValidationException.class);
        assertThatThrownBy(() -> service.updateCredit(5L, command(new BigDecimal("10000"), null, null)))
                .isInstanceOf(PlatformApiDataValidationException.class);
        assertThat(account.getSmsTotalBalance()).isEqualTo(-300);
    }

    @Test
    void aCorrectionThatLeavesNoUnitsIsRefused() {
        assertThatThrownBy(() -> service.updateCredit(5L, command(new BigDecimal("10"), null, null)))
                .isInstanceOf(PlatformApiDataValidationException.class);
        assertThat(account.getSmsTotalBalance()).isEqualTo(700);
    }

    private static JsonCommand command(final BigDecimal amount, final BigDecimal smsCost, final String note) {
        final JsonCommand command = mock(JsonCommand.class);
        when(command.parameterExists("amount")).thenReturn(amount != null);
        when(command.bigDecimalValueOfParameterNamed("amount")).thenReturn(amount);
        when(command.parameterExists("smsCost")).thenReturn(smsCost != null);
        when(command.bigDecimalValueOfParameterNamed("smsCost")).thenReturn(smsCost);
        when(command.parameterExists("note")).thenReturn(note != null);
        when(command.stringValueOfParameterNamedAllowingNull("note")).thenReturn(note);
        return command;
    }

    private static JsonCommand reverse(final String reason) {
        final JsonCommand command = mock(JsonCommand.class);
        when(command.stringValueOfParameterNamedAllowingNull("reason")).thenReturn(reason);
        return command;
    }
}
