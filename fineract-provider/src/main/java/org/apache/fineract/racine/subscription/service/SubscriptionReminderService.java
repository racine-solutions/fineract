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

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.infrastructure.core.domain.FineractContext;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.BrevoEmailClient;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.notification.service.SmsText;
import org.apache.fineract.racine.campaigns.service.CommSupport;
import org.apache.fineract.racine.campaigns.service.PhoneNumbers;
import org.apache.fineract.racine.subscription.data.SubscriptionDetailsData;
import org.apache.fineract.racine.subscription.data.SubscriptionReminderData;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ReminderKind;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Sends the subscription reminders to the institution's points of contact: one email to all of them, and one SMS to
 * each distinct mobile number from Racine's own SMS account. Each email and SMS is recorded before it is sent, so the
 * daily job and a push arriving at the same time can't send the same message twice; one that failed is tried again on
 * the next run, up to three times.
 */
@Slf4j
@Service
public class SubscriptionReminderService {

    public enum Channel {
        EMAIL, SMS
    }

    static final int MAX_ATTEMPTS = 3;
    /**
     * A payment gets a confirmation only if it was paid this recently, so old payments aren't announced when this goes
     * live.
     */
    static final int CONFIRM_PAID_WITHIN_DAYS = 30;
    /** ...and only if its push arrived this recently. */
    static final int CONFIRM_SEEN_WITHIN_DAYS = 3;
    private static final int HISTORY_SIZE = 30;

    private final JdbcTemplate jdbcTemplate;
    private final SubscriptionReadService readService;
    private final BrevoEmailClient emailClient;
    private final RacineSmsGateway smsGateway;
    private final boolean enabled;
    private final String emailSenderName;
    private final String countryCode;
    private final ExecutorService background = Executors.newSingleThreadExecutor(r -> {
        final Thread thread = new Thread(r, "subscription-reminders");
        thread.setDaemon(true);
        return thread;
    });

    public SubscriptionReminderService(final JdbcTemplate jdbcTemplate, final SubscriptionReadService readService,
            final BrevoEmailClient emailClient, final RacineSmsGateway smsGateway,
            @Value("${racine.subscription.reminders.enabled:false}") final boolean enabled,
            @Value("${racine.subscription.email-sender-name:RacinePay}") final String emailSenderName,
            @Value("${sms.default.country.code:256}") final String countryCode) {
        this.jdbcTemplate = jdbcTemplate;
        this.readService = readService;
        this.emailClient = emailClient;
        this.smsGateway = smsGateway;
        this.enabled = enabled;
        this.emailSenderName = emailSenderName;
        this.countryCode = StringUtils.defaultIfBlank(countryCode, "256").trim();
        if (!enabled) {
            log.info("Subscription reminders are off (set RACINE_SUBSCRIPTION_REMINDERS_ENABLED=true to send them)");
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** The daily job: confirmations not sent yet, then today's reminder if one is due. */
    public void sendDue() {
        if (!enabled) {
            log.info("Subscription reminders are off on this server; nothing sent for {}", tenantName());
            return;
        }
        final LocalDate today = DateUtils.getLocalDateOfTenant();
        sendConfirmations(today);
        final SubscriptionDetailsData details = readService.details();
        final Optional<SubscriptionReminderSchedule.Planned> planned = SubscriptionReminderSchedule.dueToday(details.status(),
                currentPeriodStart(details.status()), today);
        planned.ifPresent(p -> deliver(p.kind(), p.key(), p.dueDate(), context(details, null, today)));
    }

    /**
     * After a push from the BackOffice: confirms new payments straight away, on a background thread so the BackOffice
     * isn't kept waiting for the email and SMS services.
     */
    public void afterPush() {
        if (!enabled) {
            return;
        }
        final FineractContext context = ThreadLocalContextUtil.getContext();
        background.submit(() -> {
            try {
                ThreadLocalContextUtil.init(context);
                sendConfirmations(DateUtils.getLocalDateOfTenant());
            } catch (RuntimeException e) {
                log.warn("Could not send subscription payment confirmations: {}", e.getMessage(), e);
            } finally {
                ThreadLocalContextUtil.reset();
            }
        });
    }

    /** Recent reminders and the ones still to come, for the Subscription page. */
    public SubscriptionReminderData overview() {
        final LocalDate today = DateUtils.getLocalDateOfTenant();
        final SubscriptionStatusData status = readService.status();
        final List<SubscriptionReminderData.Sent> sent = jdbcTemplate
                .query("select kind, due_date, channel, recipient, status, detail, attempts, created_at, last_attempt_at "
                        + "from m_racine_subscription_reminder order by coalesce(last_attempt_at, created_at) desc, id desc limit "
                        + HISTORY_SIZE,
                        (rs, n) -> new SubscriptionReminderData.Sent(rs.getString("kind"), rs.getObject("due_date", LocalDate.class),
                                rs.getString("channel"), rs.getString("recipient"), rs.getString("status"),
                                "FAILED".equals(rs.getString("status")) || "SKIPPED".equals(rs.getString("status")) ? rs.getString("detail")
                                        : null,
                                rs.getInt("attempts"), CommSupport.utcText(dateTime(rs.getTimestamp("created_at"))),
                                CommSupport.utcText(dateTime(rs.getTimestamp("last_attempt_at")))));
        final List<SubscriptionReminderData.Next> next = SubscriptionReminderSchedule.upcoming(status, currentPeriodStart(status), today)
                .stream().map(p -> new SubscriptionReminderData.Next(p.kind().name(), p.sendOn())).toList();
        return new SubscriptionReminderData(enabled, sent, next);
    }

    void sendConfirmations(final LocalDate today) {
        final LocalDateTime seenSince = CommSupport.nowUtc().minusDays(CONFIRM_SEEN_WITHIN_DAYS);
        final List<Map<String, Object>> fresh = jdbcTemplate.queryForList(
                "select backoffice_id, reference, amount, currency, paid_on, period_start, period_end, plan, method, paid_by, "
                        + "amount_due, waived_amount, balance from m_racine_subscription_payment where status = 'ACTIVE' and first_seen_at >= ? "
                        + "and coalesce(paid_on, period_start) >= ? and period_end >= ? order by period_start",
                seenSince, today.minusDays(CONFIRM_PAID_WITHIN_DAYS), today);
        if (fresh.isEmpty()) {
            return;
        }
        final SubscriptionDetailsData details = readService.details();
        for (Map<String, Object> row : fresh) {
            final SubscriptionDetailsData.Payment payment = new SubscriptionDetailsData.Payment((String) row.get("reference"),
                    (java.math.BigDecimal) row.get("amount"), (String) row.get("currency"), localDate(row.get("paid_on")),
                    localDate(row.get("period_start")), localDate(row.get("period_end")), (String) row.get("plan"),
                    (String) row.get("method"), (String) row.get("paid_by"), (java.math.BigDecimal) row.get("amount_due"),
                    (java.math.BigDecimal) row.get("waived_amount"), (java.math.BigDecimal) row.get("balance"));
            deliver(ReminderKind.NEW_SUBSCRIPTION, "NEW:" + row.get("backoffice_id"), payment.periodEnd().plusDays(1),
                    context(details, payment, today));
        }
    }

    private void deliver(final ReminderKind kind, final String key, final LocalDate dueDate,
            final SubscriptionReminderMessages.Context context) {
        final List<SubscriptionDetailsData.Contact> contacts = readService.details().contacts();
        final List<String> emails = distinctEmails(contacts);
        if (!emails.isEmpty()) {
            final String to = String.join(", ", emails);
            final Long id = claim(key, kind, dueDate, Channel.EMAIL, to);
            if (id != null) {
                sendEmail(id, to, SubscriptionReminderMessages.email(kind, context));
            }
        }
        final String text = SmsText.fit(SubscriptionReminderMessages.sms(kind, context), null);
        for (String number : distinctNumbers(contacts, countryCode)) {
            final Long id = claim(key, kind, dueDate, Channel.SMS, number);
            if (id != null) {
                final RacineSmsGateway.Result result = smsGateway.send(number, text);
                finish(id, result.sent() ? "SENT" : smsGateway.isConfigured() ? "FAILED" : "SKIPPED", result.detail());
            }
        }
        if (emails.isEmpty() && distinctNumbers(contacts, countryCode).isEmpty()) {
            log.warn("Subscription reminder {} for {} not sent: no contact has an email address or mobile number", key, tenantName());
        }
    }

    private void sendEmail(final Long id, final String to, final SubscriptionReminderMessages.Email email) {
        if (!emailClient.isEnabled()) {
            finish(id, "SKIPPED", "Email service not configured (BREVO_API_KEY)");
            return;
        }
        final BrevoEmailClient.Result result = emailClient.sendHtmlAs(to, email.subject(), email.html(), emailSenderName);
        finish(id, result.isAccepted() ? "SENT" : "FAILED", result.isAccepted() ? null : result.response());
    }

    /**
     * Takes this reminder for sending: a new row, or a failed or skipped one that may be tried again. Null when it was
     * already sent, gave up, or another thread has it.
     */
    Long claim(final String key, final ReminderKind kind, final LocalDate dueDate, final Channel channel, final String recipient) {
        final List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "select id, status, attempts from m_racine_subscription_reminder where reminder_key = ? and channel = ? and recipient = ?",
                key, channel.name(), recipient);
        if (rows.isEmpty()) {
            try {
                jdbcTemplate.update(
                        "insert into m_racine_subscription_reminder (reminder_key, kind, due_date, channel, recipient, status, attempts, "
                                + "created_at) values (?, ?, ?, ?, ?, 'SENDING', 0, ?)",
                        key, kind.name(), dueDate, channel.name(), recipient, CommSupport.nowUtc());
            } catch (DuplicateKeyException e) {
                return null;
            }
            return jdbcTemplate.queryForObject(
                    "select id from m_racine_subscription_reminder where reminder_key = ? and channel = ? and recipient = ?", Long.class,
                    key, channel.name(), recipient);
        }
        final Map<String, Object> row = rows.get(0);
        final String status = (String) row.get("status");
        final int attempts = ((Number) row.get("attempts")).intValue();
        if (!("FAILED".equals(status) || "SKIPPED".equals(status)) || attempts >= MAX_ATTEMPTS) {
            return null;
        }
        final Long id = ((Number) row.get("id")).longValue();
        final int taken = jdbcTemplate.update("update m_racine_subscription_reminder set status = 'SENDING' where id = ? and status = ?",
                id, status);
        return taken == 1 ? id : null;
    }

    /** A skipped send (channel not set up) doesn't use up one of the three attempts. */
    private void finish(final Long id, final String status, final String detail) {
        jdbcTemplate.update(
                "update m_racine_subscription_reminder set status = ?, detail = ?, attempts = attempts + ?, last_attempt_at = ? where id = ?",
                status, StringUtils.abbreviate(detail, 1000), "SKIPPED".equals(status) ? 0 : 1, CommSupport.nowUtc(), id);
    }

    private SubscriptionReminderMessages.Context context(final SubscriptionDetailsData details,
            final SubscriptionDetailsData.Payment payment, final LocalDate today) {
        final List<String> names = details.contacts().stream().map(SubscriptionDetailsData.Contact::fullName)
                .filter(StringUtils::isNotBlank).toList();
        return new SubscriptionReminderMessages.Context(tenantName(), details.status(), details.renewal(), payment, names, today);
    }

    /** Start of the payment whose period ends on the covered-until date. */
    private LocalDate currentPeriodStart(final SubscriptionStatusData status) {
        if (status == null || status.coveredUntil() == null) {
            return null;
        }
        final List<LocalDate> starts = jdbcTemplate.query(
                "select period_start from m_racine_subscription_payment where status = 'ACTIVE' and period_end = ? "
                        + "order by period_start desc limit 1",
                (rs, n) -> rs.getObject("period_start", LocalDate.class), status.coveredUntil());
        return starts.isEmpty() ? status.coveredFrom() : starts.get(0);
    }

    /** Every contact's email address once, ignoring case. */
    static List<String> distinctEmails(final List<SubscriptionDetailsData.Contact> contacts) {
        final Set<String> seen = new LinkedHashSet<>();
        final List<String> emails = new ArrayList<>();
        for (SubscriptionDetailsData.Contact c : contacts) {
            final String email = StringUtils.trimToNull(c.email());
            if (email != null && seen.add(email.toLowerCase(Locale.ROOT))) {
                emails.add(email);
            }
        }
        return emails;
    }

    /** Every contact's mobile number once, in international form: two contacts sharing a phone get one SMS. */
    static List<String> distinctNumbers(final List<SubscriptionDetailsData.Contact> contacts, final String countryCode) {
        return contacts.stream().map(c -> PhoneNumbers.international(c.mobile(), countryCode)).filter(Objects::nonNull).distinct().toList();
    }

    private static String tenantName() {
        final FineractPlatformTenant tenant = ThreadLocalContextUtil.getTenant();
        return tenant == null ? "Your institution" : StringUtils.defaultIfBlank(tenant.getName(), tenant.getTenantIdentifier());
    }

    private static LocalDate localDate(final Object value) {
        if (value instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        return value instanceof LocalDate l ? l : null;
    }

    private static LocalDateTime dateTime(final Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }
}
