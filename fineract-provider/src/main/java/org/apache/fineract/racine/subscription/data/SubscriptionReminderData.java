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
import java.util.List;

/**
 * Renewal reminders for the Subscription page: whether this server sends them, the latest ones, and those still to come
 * for the current due date.
 */
public record SubscriptionReminderData(boolean enabled, List<Sent> sent, List<Next> next) {

    /**
     * One email or SMS.
     *
     * @param status
     *            SENT, FAILED (tried again on the next run, up to three times), SKIPPED (email or SMS not set up on the
     *            server) or SENDING
     * @param detail
     *            why it failed or was skipped
     */
    public record Sent(String kind, LocalDate dueDate, String channel, String recipient, String status, String detail, int attempts,
            String createdAt, String lastAttemptAt) {
    }

    public record Next(String kind, LocalDate sendOn) {
    }
}
