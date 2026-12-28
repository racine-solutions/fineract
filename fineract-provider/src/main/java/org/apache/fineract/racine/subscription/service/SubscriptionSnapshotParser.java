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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.racine.subscription.data.SubscriptionDetailsData;
import org.apache.fineract.racine.subscription.data.SubscriptionSnapshot;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;

/**
 * Reads the JSON body of a subscription push. Anything malformed is refused whole, so a bad push never half-applies.
 */
public final class SubscriptionSnapshotParser {

    static final int MAX_GRACE_DAYS = 90;

    private SubscriptionSnapshotParser() {}

    public static SubscriptionSnapshot parse(final String body) {
        final JsonElement root;
        try {
            root = JsonParser.parseString(StringUtils.defaultString(body));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("body is not JSON");
        }
        if (root == null || !root.isJsonObject()) {
            throw new IllegalArgumentException("body must be a JSON object");
        }
        final JsonObject json = root.getAsJsonObject();

        final JsonObject policy = object(json, "expiryPolicy");
        final ExpiryAction onExpiry = policy == null ? ExpiryAction.BLOCK_ALL
                : enumValue(ExpiryAction.class, text(policy, "onExpiry"), ExpiryAction.BLOCK_ALL, "expiryPolicy.onExpiry");
        final int graceDays = policy == null || !has(policy, "graceDays") ? 0 : policy.get("graceDays").getAsInt();
        if (graceDays < 0 || graceDays > MAX_GRACE_DAYS) {
            throw new IllegalArgumentException("expiryPolicy.graceDays must be between 0 and " + MAX_GRACE_DAYS);
        }

        final List<SubscriptionSnapshot.Payment> payments = new ArrayList<>();
        final Set<Long> seen = new HashSet<>();
        for (JsonElement e : array(json, "payments")) {
            final SubscriptionSnapshot.Payment p = payment(e.getAsJsonObject());
            if (!seen.add(p.backofficeId())) {
                throw new IllegalArgumentException("payments: backofficeId " + p.backofficeId() + " appears twice");
            }
            payments.add(p);
        }

        final List<SubscriptionSnapshot.Contact> contacts = new ArrayList<>();
        for (JsonElement e : array(json, "contacts")) {
            final JsonObject c = e.getAsJsonObject();
            contacts.add(new SubscriptionSnapshot.Contact(StringUtils.defaultIfBlank(text(c, "role"), "CONTACT").toUpperCase(Locale.ROOT),
                    text(c, "fullName"), text(c, "email"), text(c, "mobile")));
        }

        final JsonObject r = object(json, "renewal");
        final SubscriptionDetailsData.Renewal renewal = r == null ? null
                : new SubscriptionDetailsData.Renewal(decimal(r, "amount"), text(r, "currency"), text(r, "payTo"), text(r, "supportName"),
                        text(r, "supportEmail"), text(r, "supportPhone"));

        final String sentAt = text(json, "sentAt");
        final OffsetDateTime sent;
        try {
            sent = sentAt == null ? null : OffsetDateTime.parse(sentAt);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("sentAt must be an ISO date-time with offset");
        }
        return new SubscriptionSnapshot(text(json, "tenantCode"), sent, onExpiry, graceDays, payments, contacts, renewal);
    }

    private static SubscriptionSnapshot.Payment payment(final JsonObject p) {
        if (!has(p, "backofficeId")) {
            throw new IllegalArgumentException("payments: backofficeId is required");
        }
        final long id = p.get("backofficeId").getAsLong();
        final LocalDate start = date(p, "periodStart", true);
        final LocalDate end = date(p, "periodEnd", true);
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("payments[" + id + "]: periodEnd is before periodStart");
        }
        final BigDecimal amount = decimal(p, "amount");
        if (amount == null) {
            throw new IllegalArgumentException("payments[" + id + "]: amount is required");
        }
        // Pushes from before RMP-75 carry no amountDue: each payment was the full price then.
        final BigDecimal amountDue = Objects.requireNonNullElse(decimal(p, "amountDue"), amount);
        final BigDecimal waived = Objects.requireNonNullElse(decimal(p, "waivedAmount"), BigDecimal.ZERO);
        final BigDecimal balance = Objects.requireNonNullElse(decimal(p, "balance"),
                amountDue.subtract(amount).subtract(waived).max(BigDecimal.ZERO));
        notNegative(id, "amount", amount);
        notNegative(id, "amountDue", amountDue);
        notNegative(id, "waivedAmount", waived);
        notNegative(id, "balance", balance);
        final String status = StringUtils.defaultIfBlank(text(p, "status"), "ACTIVE").toUpperCase(Locale.ROOT);
        return new SubscriptionSnapshot.Payment(id, text(p, "reference"), amount,
                StringUtils.defaultIfBlank(text(p, "currency"), "UGX").toUpperCase(Locale.ROOT), date(p, "paidOn", false), start, end,
                enumValue(SubscriptionPlan.class, text(p, "plan"), null, "payments[" + id + "].plan"), text(p, "method"), text(p, "paidBy"),
                !"VOID".equals(status), amountDue, waived, balance);
    }

    private static void notNegative(final long id, final String field, final BigDecimal value) {
        if (value.signum() < 0) {
            throw new IllegalArgumentException("payments[" + id + "]: " + field + " can't be negative");
        }
    }

    private static boolean has(final JsonObject o, final String key) {
        return o.has(key) && !o.get(key).isJsonNull();
    }

    private static String text(final JsonObject o, final String key) {
        return has(o, key) ? StringUtils.trimToNull(o.get(key).getAsString()) : null;
    }

    private static JsonObject object(final JsonObject o, final String key) {
        return has(o, key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : null;
    }

    private static JsonArray array(final JsonObject o, final String key) {
        if (!has(o, key)) {
            return new JsonArray();
        }
        if (!o.get(key).isJsonArray()) {
            throw new IllegalArgumentException(key + " must be an array");
        }
        return o.getAsJsonArray(key);
    }

    private static BigDecimal decimal(final JsonObject o, final String key) {
        return has(o, key) ? o.get(key).getAsBigDecimal() : null;
    }

    private static LocalDate date(final JsonObject o, final String key, final boolean required) {
        final String value = text(o, key);
        if (value == null) {
            if (required) {
                throw new IllegalArgumentException(key + " is required");
            }
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(key + " must be yyyy-MM-dd");
        }
    }

    private static <E extends Enum<E>> E enumValue(final Class<E> type, final String value, final E fallback, final String field) {
        if (value == null) {
            if (fallback == null) {
                throw new IllegalArgumentException(field + " is required");
            }
            return fallback;
        }
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(field + " has an unknown value: " + value);
        }
    }
}
