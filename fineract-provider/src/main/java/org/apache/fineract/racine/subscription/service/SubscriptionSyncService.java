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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.fineract.racine.campaigns.service.CommSupport;
import org.apache.fineract.racine.subscription.data.SubscriptionSnapshot;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores a subscription push from the BackOffice. Each push replaces the tenant's subscription, payments and contacts.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionSyncService {

    public enum Outcome {
        APPLIED,
        /** Older than the push already stored (pushes can arrive out of order); nothing changed. */
        STALE
    }

    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public Outcome apply(final SubscriptionSnapshot snapshot, final String snapshotHash) {
        final LocalDateTime now = CommSupport.nowUtc();
        final LocalDateTime sentAt = snapshot.sentAt() == null ? now
                : snapshot.sentAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();

        final List<Map<String, Object>> rows = jdbcTemplate
                .queryForList("select id, sent_at from m_racine_subscription order by id limit 1");
        if (!rows.isEmpty()) {
            final Object stored = rows.get(0).get("sent_at");
            final LocalDateTime storedSentAt = stored instanceof Timestamp t ? t.toLocalDateTime()
                    : stored instanceof LocalDateTime l ? l : null;
            if (storedSentAt != null && sentAt.isBefore(storedSentAt)) {
                log.info("Ignored a subscription push sent at {}: a newer one ({}) is already stored", sentAt, storedSentAt);
                return Outcome.STALE;
            }
        }

        final var r = snapshot.renewal();
        final Object[] subscription = { snapshot.tenantCode(), snapshot.onExpiry().name(), snapshot.graceDays(),
                r == null ? null : r.amount(), r == null ? null : r.currency(), r == null ? null : r.payTo(),
                r == null ? null : r.supportName(), r == null ? null : r.supportEmail(), r == null ? null : r.supportPhone(), snapshotHash,
                sentAt, now };
        if (rows.isEmpty()) {
            jdbcTemplate.update("insert into m_racine_subscription (tenant_code, on_expiry, grace_days, renewal_amount, renewal_currency, "
                    + "pay_to, support_name, support_email, support_phone, snapshot_hash, sent_at, last_synced_at) "
                    + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", subscription);
        } else {
            final Object[] withId = Arrays.copyOf(subscription, subscription.length + 1);
            withId[subscription.length] = rows.get(0).get("id");
            jdbcTemplate.update("update m_racine_subscription set tenant_code = ?, on_expiry = ?, grace_days = ?, renewal_amount = ?, "
                    + "renewal_currency = ?, pay_to = ?, support_name = ?, support_email = ?, support_phone = ?, snapshot_hash = ?, "
                    + "sent_at = ?, last_synced_at = ? where id = ?", withId);
        }

        replacePayments(snapshot.payments(), now);
        jdbcTemplate.update("delete from m_racine_subscription_contact");
        for (SubscriptionSnapshot.Contact c : snapshot.contacts()) {
            jdbcTemplate.update("insert into m_racine_subscription_contact (role, full_name, email, mobile) values (?, ?, ?, ?)", c.role(),
                    c.fullName(), c.email(), c.mobile());
        }
        log.info("Subscription push applied: {} payments, {} contacts, {} with {} days' grace", snapshot.payments().size(),
                snapshot.contacts().size(), snapshot.onExpiry(), snapshot.graceDays());
        return Outcome.APPLIED;
    }

    /** Updates payments in place so first_seen_at survives; payments no longer in the push are removed. */
    private void replacePayments(final List<SubscriptionSnapshot.Payment> payments, final LocalDateTime now) {
        final Set<Long> incoming = payments.stream().map(SubscriptionSnapshot.Payment::backofficeId).collect(Collectors.toSet());
        final List<Long> existing = jdbcTemplate.queryForList("select backoffice_id from m_racine_subscription_payment", Long.class);
        for (Long id : existing) {
            if (!incoming.contains(id)) {
                jdbcTemplate.update("delete from m_racine_subscription_payment where backoffice_id = ?", id);
            }
        }
        for (SubscriptionSnapshot.Payment p : payments) {
            final Object[] values = { p.reference(), p.amount(), p.currency(), p.paidOn(), p.periodStart(), p.periodEnd(), p.plan().name(),
                    p.method(), p.paidBy(), p.active() ? "ACTIVE" : "VOID", p.amountDue(), p.waivedAmount(), p.balance(),
                    p.backofficeId() };
            if (existing.contains(p.backofficeId())) {
                jdbcTemplate.update("update m_racine_subscription_payment set reference = ?, amount = ?, currency = ?, paid_on = ?, "
                        + "period_start = ?, period_end = ?, plan = ?, method = ?, paid_by = ?, status = ?, amount_due = ?, waived_amount = ?, "
                        + "balance = ? where backoffice_id = ?", values);
            } else {
                final Object[] withSeen = Arrays.copyOf(values, values.length + 1);
                withSeen[values.length] = now;
                jdbcTemplate.update("insert into m_racine_subscription_payment (reference, amount, currency, paid_on, period_start, "
                        + "period_end, plan, method, paid_by, status, amount_due, waived_amount, balance, backoffice_id, first_seen_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", withSeen);
            }
        }
    }
}
