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
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.apache.fineract.racine.campaigns.service.CommSupport;
import org.apache.fineract.racine.subscription.data.SubscriptionDetailsData;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.PaidPeriod;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Reads the subscription the BackOffice last pushed. Only ever reads Fineract's own tables. */
@Service
@RequiredArgsConstructor
public class SubscriptionReadService {

    private final JdbcTemplate jdbcTemplate;

    /** Today's status, counted in the tenant's time zone. UNKNOWN until the first push arrives. */
    public SubscriptionStatusData status() {
        return status(DateUtils.getLocalDateOfTenant());
    }

    SubscriptionStatusData status(final LocalDate today) {
        final List<Map<String, Object>> rows = jdbcTemplate
                .queryForList("select on_expiry, grace_days, last_synced_at from m_racine_subscription order by id limit 1");
        if (rows.isEmpty()) {
            return SubscriptionStatusData.unknown(ExpiryAction.BLOCK_ALL, 0, null);
        }
        final Map<String, Object> row = rows.get(0);
        final List<PaidPeriod> periods = jdbcTemplate.query(
                "select period_start, period_end, plan from m_racine_subscription_payment where status = 'ACTIVE'",
                (rs, n) -> new PaidPeriod(rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
                        SubscriptionPlan.valueOf(rs.getString("plan"))));
        return SubscriptionStatusCalculator.calculate(periods, ExpiryAction.valueOf((String) row.get("on_expiry")),
                ((Number) row.get("grace_days")).intValue(), today, CommSupport.utcText(dateTime(row.get("last_synced_at"))))
                .withOutstanding(outstanding());
    }

    /** The unpaid balance across active subscriptions, or null when nothing is owed. */
    private SubscriptionStatusData.Outstanding outstanding() {
        final List<SubscriptionStatusData.Outstanding> owed = jdbcTemplate.query(
                "select sum(balance) as balance, max(currency) as currency from m_racine_subscription_payment "
                        + "where status = 'ACTIVE' and balance > 0",
                (rs, n) -> new SubscriptionStatusData.Outstanding(rs.getBigDecimal("balance"), rs.getString("currency")));
        return owed.isEmpty() || owed.get(0).balance() == null || owed.get(0).balance().signum() <= 0 ? null : owed.get(0);
    }

    public SubscriptionDetailsData details() {
        final List<SubscriptionDetailsData.Payment> payments = jdbcTemplate.query(
                "select reference, amount, currency, paid_on, period_start, period_end, plan, method, paid_by, amount_due, "
                        + "waived_amount, balance from m_racine_subscription_payment where status = 'ACTIVE' "
                        + "order by period_start desc, id desc",
                (rs, n) -> new SubscriptionDetailsData.Payment(rs.getString("reference"), rs.getBigDecimal("amount"),
                        rs.getString("currency"), rs.getObject("paid_on", LocalDate.class), rs.getObject("period_start", LocalDate.class),
                        rs.getObject("period_end", LocalDate.class), rs.getString("plan"), rs.getString("method"), rs.getString("paid_by"),
                        rs.getBigDecimal("amount_due"), rs.getBigDecimal("waived_amount"), rs.getBigDecimal("balance")));
        final List<SubscriptionDetailsData.Contact> contacts = jdbcTemplate.query(
                "select role, full_name, email, mobile from m_racine_subscription_contact order by id",
                (rs, n) -> new SubscriptionDetailsData.Contact(rs.getString("role"), rs.getString("full_name"), rs.getString("email"),
                        rs.getString("mobile")));
        final List<SubscriptionDetailsData.Renewal> renewal = jdbcTemplate.query(
                "select renewal_amount, renewal_currency, pay_to, support_name, support_email, support_phone "
                        + "from m_racine_subscription order by id limit 1",
                (rs, n) -> new SubscriptionDetailsData.Renewal(rs.getBigDecimal("renewal_amount"), rs.getString("renewal_currency"),
                        rs.getString("pay_to"), rs.getString("support_name"), rs.getString("support_email"),
                        rs.getString("support_phone")));
        return new SubscriptionDetailsData(status(), payments, contacts, renewal.isEmpty() ? null : renewal.get(0));
    }

    private static LocalDateTime dateTime(final Object value) {
        if (value instanceof Timestamp t) {
            return t.toLocalDateTime();
        }
        return value instanceof LocalDateTime l ? l : null;
    }
}
