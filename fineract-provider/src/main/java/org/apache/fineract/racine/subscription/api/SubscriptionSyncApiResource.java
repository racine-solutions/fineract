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
package org.apache.fineract.racine.subscription.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.racine.subscription.data.SubscriptionSnapshot;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.service.SubscriptionGate;
import org.apache.fineract.racine.subscription.service.SubscriptionReadService;
import org.apache.fineract.racine.subscription.service.SubscriptionReminderService;
import org.apache.fineract.racine.subscription.service.SubscriptionSnapshotParser;
import org.apache.fineract.racine.subscription.service.SubscriptionSyncService;
import org.apache.fineract.racine.subscription.service.SubscriptionSyncSignature;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Where the BackOffice pushes a tenant's subscription. The BackOffice can't sign in as a tenant user (once a tenant has
 * expired every sign-in is refused), so this endpoint is open to the network and checks an HMAC signature made with
 * {@code RACINE_SUBSCRIPTION_SYNC_SECRET} instead. While no secret is set, every push is refused. The tenant comes from
 * the usual {@code Fineract-Platform-TenantId} header.
 */
@Slf4j
@Path("/v1/racine/subscription/sync")
@Component
@Tag(name = "Subscription Sync", description = "Called by the Racine BackOffice, not by staff")
public class SubscriptionSyncApiResource {

    private final SubscriptionSyncService syncService;
    private final SubscriptionReadService readService;
    private final SubscriptionReminderService reminderService;
    private final SubscriptionGate gate;
    private final String secret;

    public SubscriptionSyncApiResource(final SubscriptionSyncService syncService, final SubscriptionReadService readService,
            final SubscriptionReminderService reminderService, final SubscriptionGate gate,
            @Value("${racine.subscription.sync-secret:}") final String secret) {
        this.syncService = syncService;
        this.readService = readService;
        this.reminderService = reminderService;
        this.gate = gate;
        this.secret = secret;
    }

    @POST
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Receive the tenant's subscription from the BackOffice", description = "Headers: X-Racine-Timestamp (epoch "
            + "seconds) and X-Racine-Signature (sha256=<hex HMAC-SHA256 of timestamp + \".\" + body>). The body replaces the "
            + "tenant's whole subscription: expiry settings, payments, contacts and renewal details.")
    public Response receive(@HeaderParam("X-Racine-Timestamp") final String timestamp,
            @HeaderParam("X-Racine-Signature") final String signature, final String body) {
        final SubscriptionSyncSignature.Result check = SubscriptionSyncSignature.verify(secret, timestamp, signature, body, Instant.now());
        if (check != SubscriptionSyncSignature.Result.VALID) {
            log.warn("Subscription push refused: {}",
                    check == SubscriptionSyncSignature.Result.NO_SECRET ? "RACINE_SUBSCRIPTION_SYNC_SECRET is not set"
                            : "signature " + check.name().toLowerCase(Locale.ROOT));
            return Response.status(Response.Status.FORBIDDEN).entity(Map.of("error", "forbidden")).build();
        }
        final SubscriptionSnapshot snapshot;
        try {
            snapshot = SubscriptionSnapshotParser.parse(body);
        } catch (IllegalArgumentException e) {
            return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error", e.getMessage())).build();
        }
        final String hash = sha256(body);
        final SubscriptionSyncService.Outcome outcome = syncService.apply(snapshot, hash);
        if (outcome == SubscriptionSyncService.Outcome.APPLIED) {
            // A renewal lifts a block on the very next request, not after the cached status expires
            gate.evict(ThreadLocalContextUtil.getTenant().getTenantIdentifier());
            // A new payment gets its confirmation now, not at the next daily run
            reminderService.afterPush();
        }
        final SubscriptionStatusData status = readService.status();
        final Map<String, Object> result = new LinkedHashMap<>();
        result.put("outcome", outcome.name());
        result.put("level", status.level().name());
        if (status.dueDate() != null) {
            result.put("dueDate", status.dueDate().toString());
        }
        return Response.ok(result).build();
    }

    private static String sha256(final String body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
