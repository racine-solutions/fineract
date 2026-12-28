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
package org.apache.fineract.racine.subscription.data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;

/** One push from the BackOffice: the tenant's whole subscription. Each push replaces the previous one. */
public record SubscriptionSnapshot(String tenantCode, OffsetDateTime sentAt, ExpiryAction onExpiry, int graceDays, List<Payment> payments,
        List<Contact> contacts, SubscriptionDetailsData.Renewal renewal) {

    /**
     * One subscription. A subscription can be paid in parts (RMP-75), so {@code amount} is what has been paid so far,
     * {@code amountDue} its full price, {@code waivedAmount} what Racine wrote off and {@code balance} what is still
     * owed.
     */
    public record Payment(long backofficeId, String reference, BigDecimal amount, String currency, LocalDate paidOn, LocalDate periodStart,
            LocalDate periodEnd, SubscriptionPlan plan, String method, String paidBy, boolean active, BigDecimal amountDue,
            BigDecimal waivedAmount, BigDecimal balance) {
    }

    public record Contact(String role, String fullName, String email, String mobile) {
    }
}
