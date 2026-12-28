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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResult;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResultBuilder;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.apache.fineract.infrastructure.event.sms.service.SmsAccountCreditWritePlatformService;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.notification.domain.SmsNotificationAccount;
import org.apache.fineract.notification.domain.SmsNotificationAccountRepository;
import org.apache.fineract.notification.domain.SmsNotificationAccountTransaction;
import org.apache.fineract.notification.domain.SmsNotificationAccountTransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class SmsAccountCreditWritePlatformServiceImpl implements SmsAccountCreditWritePlatformService {

    private static final Long ACCOUNT_ID = 1L;
    private static final int MAX_TEXT = 500;

    private final SmsNotificationAccountRepository accountRepository;
    private final SmsNotificationAccountTransactionRepository transactionRepository;
    private final PlatformSecurityContext context;

    @Override
    @Transactional
    public CommandProcessingResult creditAccount(final JsonCommand command) {

        final BigDecimal amount = command.bigDecimalValueOfParameterNamed("amount");
        final BigDecimal smsCost = command.bigDecimalValueOfParameterNamed("smsCost");
        final String note = command.stringValueOfParameterNamedAllowingNull("note");

        validateInputs(amount, smsCost);

        // ── 1. Load the account ──────────────────────────────────────────────
        final SmsNotificationAccount account = accountRepository.findById(ACCOUNT_ID)
                .orElseThrow(() -> new PlatformApiDataValidationException("error.msg.sms.account.not.found",
                        "SMS notification account does not exist. Please create one first.", "accountId"));

        if (!Boolean.TRUE.equals(account.getIsActive())) {
            throw new PlatformApiDataValidationException("error.msg.sms.account.not.active",
                    "SMS notification account is not active. Please activate it before crediting.", "isActive");
        }

        // ── 2. Derive SMS credit units ───────────────────────────────────────
        final int smsCredit = amount.divide(smsCost, 0, RoundingMode.FLOOR).intValue();

        if (smsCredit <= 0) {
            throw new PlatformApiDataValidationException("error.msg.sms.credit.zero",
                    "The supplied amount and smsCost result in zero SMS credits. Please review the values.", "smsCredit");
        }

        // ── 3. Capture previous balance for audit ────────────────────────────
        final int previousBalance = account.getSmsTotalBalance() != null ? account.getSmsTotalBalance() : 0;

        // ── 4. Persist the transaction record ───────────────────────────────
        final SmsNotificationAccountTransaction transaction = new SmsNotificationAccountTransaction().setAmount(amount).setSmsCost(smsCost)
                .setSmsCredit(smsCredit).setPreviousBalance(previousBalance).setNote(note);

        final SmsNotificationAccountTransaction saved = transactionRepository.saveAndFlush(transaction);

        // ── 5. Update the account ────────────────────────────────────────────
        final BigDecimal currentTotal = account.getTotalPaymentAmount() != null ? account.getTotalPaymentAmount() : BigDecimal.ZERO;
        final int currentCredit = account.getSmsTotalCredit() != null ? account.getSmsTotalCredit() : 0;
        final int newBalance = previousBalance + smsCredit;

        account.setTotalPaymentAmount(currentTotal.add(amount));
        account.setSmsTotalCredit(currentCredit + smsCredit);
        account.setSmsTotalBalance(newBalance);
        accountRepository.saveAndFlush(account);

        log.info("SMS account credited: +{} units. New balance: {}. Transaction id: {}", smsCredit, newBalance, saved.getId());

        final Map<String, Object> changes = new HashMap<>();
        changes.put("smsCredit", smsCredit);
        changes.put("previousBalance", previousBalance);
        changes.put("newBalance", newBalance);
        changes.put("totalPaymentAmount", account.getTotalPaymentAmount());

        return new CommandProcessingResultBuilder().withCommandId(command.commandId()).withEntityId(saved.getId()).with(changes).build();
    }

    @Override
    @Transactional
    public CommandProcessingResult updateCredit(final Long transactionId, final JsonCommand command) {
        final SmsNotificationAccountTransaction transaction = activeTransaction(transactionId, "changed");

        final BigDecimal amount = command.parameterExists("amount") ? command.bigDecimalValueOfParameterNamed("amount")
                : transaction.getAmount();
        final BigDecimal smsCost = command.parameterExists("smsCost") ? command.bigDecimalValueOfParameterNamed("smsCost")
                : transaction.getSmsCost();
        final String note = command.parameterExists("note") ? command.stringValueOfParameterNamedAllowingNull("note")
                : transaction.getNote();
        validateInputs(amount, smsCost);
        validateNote(note);

        final int smsCredit = units(amount, smsCost);
        final int unitDelta = smsCredit - transaction.getSmsCredit();
        final BigDecimal amountDelta = amount.subtract(transaction.getAmount());

        final Map<String, Object> changes = new HashMap<>();
        if (amount.compareTo(transaction.getAmount()) != 0) {
            changes.put("amount", amount);
        }
        if (smsCost.compareTo(transaction.getSmsCost()) != 0) {
            changes.put("smsCost", smsCost);
        }
        if (!Objects.equals(note, transaction.getNote())) {
            changes.put("note", note);
        }

        transaction.setAmount(amount).setSmsCost(smsCost).setSmsCredit(smsCredit).setNote(note);
        transactionRepository.saveAndFlush(transaction);

        final SmsNotificationAccount account = adjustAccount(unitDelta, amountDelta);
        changes.put("smsCredit", smsCredit);
        changes.put("unitDelta", unitDelta);
        changes.put("newBalance", account.getSmsTotalBalance());
        log.info("SMS top-up {} corrected: {} units ({} change). New balance: {}", transactionId, smsCredit, unitDelta,
                account.getSmsTotalBalance());
        return new CommandProcessingResultBuilder().withCommandId(command.commandId()).withEntityId(transactionId).with(changes).build();
    }

    @Override
    @Transactional
    public CommandProcessingResult reverseCredit(final Long transactionId, final JsonCommand command) {
        final String reason = StringUtils.trimToNull(command.stringValueOfParameterNamedAllowingNull("reason"));
        if (reason == null) {
            throw new PlatformApiDataValidationException("error.msg.sms.credit.reversal.reason.required",
                    "Give a reason for reversing this top-up.", "reason");
        }
        if (reason.length() > MAX_TEXT) {
            throw new PlatformApiDataValidationException("error.msg.sms.credit.reversal.reason.too.long",
                    "The reason can't be longer than " + MAX_TEXT + " characters.", "reason");
        }
        final SmsNotificationAccountTransaction transaction = activeTransaction(transactionId, "reversed");

        transaction.setStatus(SmsNotificationAccountTransaction.STATUS_REVERSED).setReversalReason(reason)
                .setReversedOnUtc(DateUtils.getAuditOffsetDateTime()).setReversedBy(context.authenticatedUser().getId());
        transactionRepository.saveAndFlush(transaction);

        final SmsNotificationAccount account = adjustAccount(-transaction.getSmsCredit(), transaction.getAmount().negate());
        log.info("SMS top-up {} reversed: -{} units. New balance: {}", transactionId, transaction.getSmsCredit(),
                account.getSmsTotalBalance());

        final Map<String, Object> changes = new HashMap<>();
        changes.put("status", SmsNotificationAccountTransaction.STATUS_REVERSED);
        changes.put("reason", reason);
        changes.put("unitDelta", -transaction.getSmsCredit());
        changes.put("newBalance", account.getSmsTotalBalance());
        return new CommandProcessingResultBuilder().withCommandId(command.commandId()).withEntityId(transactionId).with(changes).build();
    }

    private SmsNotificationAccountTransaction activeTransaction(final Long transactionId, final String verb) {
        final SmsNotificationAccountTransaction transaction = transactionRepository.findById(transactionId)
                .orElseThrow(() -> new PlatformApiDataValidationException("error.msg.sms.credit.not.found",
                        "SMS top-up " + transactionId + " does not exist.", "transactionId"));
        if (transaction.isReversed()) {
            throw new PlatformApiDataValidationException("error.msg.sms.credit.already.reversed",
                    "SMS top-up " + transactionId + " was reversed and can't be " + verb + ".", "transactionId");
        }
        return transaction;
    }

    /**
     * Applies a change in units and money to the account. The balance may go below zero; sending stops until it is
     * topped up.
     */
    private SmsNotificationAccount adjustAccount(final int unitDelta, final BigDecimal amountDelta) {
        final SmsNotificationAccount account = accountRepository.findById(ACCOUNT_ID)
                .orElseThrow(() -> new PlatformApiDataValidationException("error.msg.sms.account.not.found",
                        "SMS notification account does not exist.", "accountId"));
        final BigDecimal total = account.getTotalPaymentAmount() != null ? account.getTotalPaymentAmount() : BigDecimal.ZERO;
        final int credit = account.getSmsTotalCredit() != null ? account.getSmsTotalCredit() : 0;
        final int balance = account.getSmsTotalBalance() != null ? account.getSmsTotalBalance() : 0;
        account.setTotalPaymentAmount(total.add(amountDelta));
        account.setSmsTotalCredit(credit + unitDelta);
        account.setSmsTotalBalance(balance + unitDelta);
        return accountRepository.saveAndFlush(account);
    }

    static int units(final BigDecimal amount, final BigDecimal smsCost) {
        final int smsCredit = amount.divide(smsCost, 0, RoundingMode.FLOOR).intValue();
        if (smsCredit <= 0) {
            throw new PlatformApiDataValidationException("error.msg.sms.credit.zero",
                    "The supplied amount and smsCost result in zero SMS credits. Please review the values.", "smsCredit");
        }
        return smsCredit;
    }

    private static void validateNote(final String note) {
        if (note != null && note.length() > MAX_TEXT) {
            throw new PlatformApiDataValidationException("error.msg.sms.credit.note.too.long",
                    "The note can't be longer than " + MAX_TEXT + " characters.", "note");
        }
    }

    private void validateInputs(final BigDecimal amount, final BigDecimal smsCost) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new PlatformApiDataValidationException("error.msg.sms.credit.amount.invalid", "Amount must be a positive value.",
                    "amount");
        }
        if (smsCost == null || smsCost.compareTo(BigDecimal.ZERO) <= 0) {
            throw new PlatformApiDataValidationException("error.msg.sms.credit.smsCost.invalid", "smsCost must be a positive value.",
                    "smsCost");
        }
    }
}
