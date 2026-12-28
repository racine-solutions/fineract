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
package org.apache.fineract.infrastructure.event.sms.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.commands.domain.CommandWrapper;
import org.apache.fineract.commands.service.CommandWrapperBuilder;
import org.apache.fineract.commands.service.PortfolioCommandSourceWritePlatformService;
import org.apache.fineract.infrastructure.core.api.ApiRequestParameterHelper;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResult;
import org.apache.fineract.infrastructure.core.serialization.ApiRequestJsonSerializationSettings;
import org.apache.fineract.infrastructure.core.serialization.DefaultToApiJsonSerializer;
import org.apache.fineract.infrastructure.core.service.Page;
import org.apache.fineract.infrastructure.core.service.SearchParameters;
import org.apache.fineract.infrastructure.event.external.data.SmsCreditStatusData;
import org.apache.fineract.infrastructure.event.external.data.SmsEventConfigurationData;
import org.apache.fineract.infrastructure.event.external.data.SmsNotificationAccountData;
import org.apache.fineract.infrastructure.event.external.data.SmsNotificationMessageData;
import org.apache.fineract.infrastructure.event.external.data.SmsWalletTransactionData;
import org.apache.fineract.infrastructure.event.sms.service.SmsEventConfigurationReadPlatformService;
import org.apache.fineract.infrastructure.event.sms.service.SmsNotificationReadPlatformService;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.springframework.stereotype.Component;

@RequiredArgsConstructor
@Path("/v1/sms")
@Component
@Tag(name = "SMS event configuration", description = "SMS event configuration enables user to enable/disable event posting to downstream message channel")
public class SmsEventConfigurationApiResource {

    private static final Set<String> RESPONSE_DATA_PARAMETERS = new HashSet<>(Arrays.asList("type", "enabled"));

    private static final String RESOURCE_NAME_FOR_PERMISSIONS = "SMS_EVENT_CONFIGURATION";

    private final PlatformSecurityContext context;
    private final ApiRequestParameterHelper apiRequestParameterHelper;
    private final PortfolioCommandSourceWritePlatformService commandWritePlatformService;
    private final DefaultToApiJsonSerializer<SmsEventConfigurationData> jsonSerializer;
    private final DefaultToApiJsonSerializer<SmsNotificationAccountData> accountSerializer;
    private final DefaultToApiJsonSerializer<SmsCreditStatusData> creditStatusSerializer;
    private final DefaultToApiJsonSerializer<Page<SmsNotificationMessageData>> messagesSerializer;
    private final DefaultToApiJsonSerializer<Page<SmsWalletTransactionData>> walletTransactionsSerializer;
    private final SmsEventConfigurationReadPlatformService readPlatformService;
    private final SmsNotificationReadPlatformService smsNotificationReadPlatformService;

    @GET
    @Path("/smsevents/configuration")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    public String retrieveSmsEventConfiguration(@Context final UriInfo uriInfo) {
        context.authenticatedUser().validateHasReadPermission(RESOURCE_NAME_FOR_PERMISSIONS);
        final SmsEventConfigurationData configurationData = readPlatformService.findAllSmsEventConfigurations();
        final ApiRequestJsonSerializationSettings settings = apiRequestParameterHelper.process(uriInfo.getQueryParameters());
        return jsonSerializer.serialize(settings, configurationData, RESPONSE_DATA_PARAMETERS);
    }

    @PUT
    @Path("/smsevents/configuration")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    public String updateSmsEventConfigurationsDetails(@Parameter(hidden = true) final String apiRequestBodyAsJson) {
        context.authenticatedUser().validateHasUpdatePermission(RESOURCE_NAME_FOR_PERMISSIONS);
        final CommandWrapper commandRequest = new CommandWrapperBuilder().updateSmsEventConfigurations().withJson(apiRequestBodyAsJson)
                .build();
        final CommandProcessingResult result = this.commandWritePlatformService.logCommandSource(commandRequest);
        return this.jsonSerializer.serialize(result);
    }

    @GET
    @Path("/account")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    public String retrieveSmsAccount(@Context final UriInfo uriInfo) {
        context.authenticatedUser().validateHasReadPermission(RESOURCE_NAME_FOR_PERMISSIONS);
        final SmsNotificationAccountData accountData = smsNotificationReadPlatformService.retrieveSmsAccount();
        final ApiRequestJsonSerializationSettings settings = apiRequestParameterHelper.process(uriInfo.getQueryParameters());
        return accountSerializer.serialize(settings, accountData);
    }

    /**
     * The SMS credit left and whether it is running low. Any logged-in staff user may read it: it feeds the low-credit
     * banner shown to everyone, not only those who manage SMS.
     */
    @GET
    @Path("/account/status")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    public String retrieveSmsCreditStatus(@Context final UriInfo uriInfo) {
        context.authenticatedUser();
        final ApiRequestJsonSerializationSettings settings = apiRequestParameterHelper.process(uriInfo.getQueryParameters());
        return creditStatusSerializer.serialize(settings, smsNotificationReadPlatformService.retrieveCreditStatus());
    }

    @GET
    @Path("/messages")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    public String retrieveSmsMessages(@Context final UriInfo uriInfo,
            @QueryParam("offset") @Parameter(description = "offset") final Integer offset,
            @QueryParam("limit") @DefaultValue("50") @Parameter(description = "limit") final Integer limit) {
        context.authenticatedUser().validateHasReadPermission(RESOURCE_NAME_FOR_PERMISSIONS);
        final SearchParameters searchParameters = SearchParameters.builder().limit(limit).offset(offset).build();
        final Page<SmsNotificationMessageData> messages = smsNotificationReadPlatformService.retrieveMessages(searchParameters);
        final ApiRequestJsonSerializationSettings settings = apiRequestParameterHelper.process(uriInfo.getQueryParameters());
        return messagesSerializer.serialize(settings, messages);
    }

    @GET
    @Path("/getSmsWalletTransactions")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    public String retrieveWalletTransactions(@Context final UriInfo uriInfo,
            @QueryParam("offset") @Parameter(description = "offset") final Integer offset,
            @QueryParam("limit") @DefaultValue("50") @Parameter(description = "limit") final Integer limit) {
        context.authenticatedUser().validateHasReadPermission(RESOURCE_NAME_FOR_PERMISSIONS);
        final SearchParameters searchParameters = SearchParameters.builder().limit(limit).offset(offset).build();
        final Page<SmsWalletTransactionData> transactions = smsNotificationReadPlatformService.retrieveWalletTransactions(searchParameters);
        final ApiRequestJsonSerializationSettings settings = apiRequestParameterHelper.process(uriInfo.getQueryParameters());
        return walletTransactionsSerializer.serialize(settings, transactions);
    }

    @POST
    @Path("/credit")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    public String creditSmsAccount(@Parameter(hidden = true) final String apiRequestBodyAsJson) {
        context.authenticatedUser();
        final CommandWrapper commandRequest = new CommandWrapperBuilder().creditSmsNotificationAccount().withJson(apiRequestBodyAsJson)
                .build();
        final CommandProcessingResult result = commandWritePlatformService.logCommandSource(commandRequest);
        return jsonSerializer.serialize(result);
    }

    @PUT
    @Path("/credit/{transactionId}")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Correct an SMS top-up", description = "Changes the amount, SMS cost or note of a top-up captured wrongly. "
            + "The SMS units are worked out again and only the difference is applied to the balance.")
    public String updateSmsCredit(@PathParam("transactionId") final Long transactionId,
            @Parameter(hidden = true) final String apiRequestBodyAsJson) {
        context.authenticatedUser();
        final CommandWrapper commandRequest = new CommandWrapperBuilder().updateSmsNotificationAccountCredit(transactionId)
                .withJson(apiRequestBodyAsJson).build();
        return jsonSerializer.serialize(commandWritePlatformService.logCommandSource(commandRequest));
    }

    @POST
    @Path("/credit/{transactionId}/reverse")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Reverse an SMS top-up", description = "Takes the top-up's SMS units off the balance. Needs a reason.")
    public String reverseSmsCredit(@PathParam("transactionId") final Long transactionId,
            @Parameter(hidden = true) final String apiRequestBodyAsJson) {
        context.authenticatedUser();
        final CommandWrapper commandRequest = new CommandWrapperBuilder().reverseSmsNotificationAccountCredit(transactionId)
                .withJson(apiRequestBodyAsJson).build();
        return jsonSerializer.serialize(commandWritePlatformService.logCommandSource(commandRequest));
    }
}
