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

import java.time.LocalDate;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.SubscriptionLevel;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;

/**
 * The tenant's subscription on one day: what the banner reads.
 *
 * @param coveredUntil
 *            last day of access paid for
 * @param dueDate
 *            the day after coveredUntil, when payment is due
 * @param daysLeft
 *            days from today to the due date; 0 or less once it has passed
 * @param graceEndsOn
 *            last day of the grace period, or null with no grace
 * @param restrictedFrom
 *            the day the tenant's expiry action starts to apply
 */
public record SubscriptionStatusData(SubscriptionLevel level, SubscriptionPlan plan, LocalDate coveredFrom, LocalDate coveredUntil,
        LocalDate dueDate, Long daysLeft, ExpiryAction onExpiry, int graceDays, LocalDate graceEndsOn, LocalDate restrictedFrom,
        String lastSyncedAt) {

    public static SubscriptionStatusData unknown(final ExpiryAction onExpiry, final int graceDays, final String lastSyncedAt) {
        return new SubscriptionStatusData(SubscriptionLevel.UNKNOWN, null, null, null, null, null, onExpiry, graceDays, null, null,
                lastSyncedAt);
    }

    /** True once the tenant's expiry action applies. */
    public boolean isRestricted() {
        return level == SubscriptionLevel.EXPIRED;
    }
}
