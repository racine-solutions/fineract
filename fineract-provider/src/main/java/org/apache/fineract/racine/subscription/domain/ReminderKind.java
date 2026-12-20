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
package org.apache.fineract.racine.subscription.domain;

/**
 * The messages sent to the institution's points of contact about its RacinePay subscription. Before the due date a
 * reminder goes out 30 days ahead and then weekly; then one on the due date and, with a grace period, one the day
 * restrictions start. Every new payment gets a confirmation.
 */
public enum ReminderKind {

    DUE_30(30), DUE_23(23), DUE_16(16), DUE_9(9), DUE_2(2),
    /** The due date itself: payment is due today. */
    DUE_DATE(0),
    /** The day the grace period has ended and the expiry action starts. Only for tenants with grace. */
    GRACE_END(null),
    /** A payment was received: says the period it covers and the next due date. */
    NEW_SUBSCRIPTION(null);

    /** Days before the due date, for the reminders sent ahead of it. */
    private final Integer daysBefore;

    ReminderKind(final Integer daysBefore) {
        this.daysBefore = daysBefore;
    }

    public Integer daysBefore() {
        return daysBefore;
    }

    /** True for the reminders sent before the due date. */
    public boolean isAhead() {
        return daysBefore != null && daysBefore > 0;
    }
}
