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
import java.util.List;

/** Everything the Subscription page shows: status, payments, the MFI's contacts and how to renew. */
public record SubscriptionDetailsData(SubscriptionStatusData status, List<Payment> payments, List<Contact> contacts, Renewal renewal) {

    /** {@code amount} is what has been paid so far; {@code balance} is what is still owed for the period. */
    public record Payment(String reference, BigDecimal amount, String currency, LocalDate paidOn, LocalDate periodStart,
            LocalDate periodEnd, String plan, String method, String paidBy, BigDecimal amountDue, BigDecimal waivedAmount,
            BigDecimal balance) {

        public boolean owesBalance() {
            return balance != null && balance.signum() > 0;
        }
    }

    public record Contact(String role, String fullName, String email, String mobile) {
    }

    public record Renewal(BigDecimal amount, String currency, String payTo, String supportName, String supportEmail, String supportPhone) {
    }
}
