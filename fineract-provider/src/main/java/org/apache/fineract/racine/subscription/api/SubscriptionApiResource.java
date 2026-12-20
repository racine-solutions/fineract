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
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.racine.subscription.data.SubscriptionDetailsData;
import org.apache.fineract.racine.subscription.data.SubscriptionReminderData;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.service.SubscriptionReadService;
import org.apache.fineract.racine.subscription.service.SubscriptionReminderService;
import org.springframework.stereotype.Component;

/**
 * The tenant's RacinePay subscription, as last pushed by the BackOffice. Read-only: it is managed in the BackOffice.
 */
@Path("/v1/racine/subscription")
@Component
@Tag(name = "Subscription", description = "The institution's RacinePay subscription")
@RequiredArgsConstructor
public class SubscriptionApiResource {

    static final String RESOURCE = "TENANTSUBSCRIPTION";

    private final PlatformSecurityContext context;
    private final SubscriptionReadService readService;
    private final SubscriptionReminderService reminderService;

    @GET
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Subscription details", description = "Status, payments with the period each covered, the institution's "
            + "contacts for reminders, and how to renew. Needs READ_TENANTSUBSCRIPTION.")
    public SubscriptionDetailsData retrieve() {
        context.authenticatedUser().validateHasReadPermission(RESOURCE);
        return readService.details();
    }

    @GET
    @Path("status")
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Subscription status for the banner", description = "Any signed-in user: the level (UNKNOWN, OK, NOTICE, "
            + "WARNING, CRITICAL, GRACE or EXPIRED), the dates and days left.")
    public SubscriptionStatusData status() {
        context.authenticatedUser();
        return readService.status();
    }

    @GET
    @Path("reminders")
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Renewal reminders", description = "Whether this server sends reminders, the latest emails and SMS sent "
            + "to the institution's contacts, and the reminders still to come. Needs READ_TENANTSUBSCRIPTION.")
    public SubscriptionReminderData reminders() {
        context.authenticatedUser().validateHasReadPermission(RESOURCE);
        return reminderService.overview();
    }
}
