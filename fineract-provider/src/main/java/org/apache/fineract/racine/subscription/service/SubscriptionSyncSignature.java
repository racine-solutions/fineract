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

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks that a subscription push really came from the BackOffice. The BackOffice signs {@code timestamp + "." + body}
 * with HMAC-SHA256 and a secret both sides share, and sends {@code X-Racine-Timestamp} (epoch seconds) and
 * {@code X-Racine-Signature: sha256=<hex>}. A push older than five minutes is refused so a captured one can't be
 * replayed later. A tenant's own staff password can't produce the signature, so they can't extend their own
 * subscription.
 */
public final class SubscriptionSyncSignature {

    static final long MAX_AGE_SECONDS = 300;
    private static final String PREFIX = "sha256=";

    private SubscriptionSyncSignature() {}

    public enum Result {
        VALID, NO_SECRET, MISSING, EXPIRED, INVALID
    }

    public static Result verify(final String secret, final String timestamp, final String signature, final String body, final Instant now) {
        if (secret == null || secret.isBlank()) {
            return Result.NO_SECRET;
        }
        if (timestamp == null || signature == null || !signature.startsWith(PREFIX)) {
            return Result.MISSING;
        }
        final long sentAt;
        try {
            sentAt = Long.parseLong(timestamp.trim());
        } catch (NumberFormatException e) {
            return Result.MISSING;
        }
        if (Math.abs(now.getEpochSecond() - sentAt) > MAX_AGE_SECONDS) {
            return Result.EXPIRED;
        }
        final byte[] expected = sign(secret, timestamp.trim(), body).getBytes(StandardCharsets.US_ASCII);
        final byte[] given = signature.substring(PREFIX.length()).trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, given) ? Result.VALID : Result.INVALID;
    }

    /** Hex HMAC-SHA256 of {@code timestamp + "." + body}: what the BackOffice sends after "sha256=". */
    public static String sign(final String secret, final String timestamp, final String body) {
        try {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            final byte[] digest = mac.doFinal((timestamp + "." + (body == null ? "" : body)).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }
}
