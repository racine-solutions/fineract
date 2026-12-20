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

import com.google.gson.Gson;
import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.notification.data.SmsMessageData;
import org.apache.fineract.notification.data.SmsNotificationData;
import org.apache.fineract.notification.data.SmsUserData;
import org.apache.fineract.notification.service.SMSNotificationWritePlatformServiceImpl;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sends SMS from Racine Solutions' own gateway account (racine.sms.*). Unlike tenant SMS it never checks or debits the
 * tenant's SMS credit, ignores the tenant's SMS on/off switch and is not added to the tenant's message history.
 */
@Slf4j
@Component
public class RacineSmsGateway {

    private static final MediaType FORM = MediaType.parse("application/x-www-form-urlencoded");
    private static final Gson GSON = new Gson();

    /** What the gateway did with one message. The detail never holds the gateway credentials. */
    public record Result(boolean sent, String detail) {
    }

    private final String url;
    private final String method;
    private final String username;
    private final String password;
    private final String senderId;
    private final OkHttpClient client = new OkHttpClient.Builder().callTimeout(Duration.ofSeconds(30)).build();

    public RacineSmsGateway(@Value("${racine.sms.url:}") final String url, @Value("${racine.sms.method:}") final String method,
            @Value("${racine.sms.username:}") final String username, @Value("${racine.sms.password:}") final String password,
            @Value("${racine.sms.sender-id:}") final String senderId) {
        this.url = StringUtils.trimToEmpty(url);
        this.method = StringUtils.trimToEmpty(method);
        this.username = StringUtils.trimToEmpty(username);
        this.password = StringUtils.trimToEmpty(password);
        this.senderId = StringUtils.trimToEmpty(senderId);
    }

    /** False while the gateway URL is missing or still the "XXXX" placeholder from application.properties. */
    public boolean isConfigured() {
        return url.startsWith("http") && StringUtils.isNotBlank(username) && !username.matches("X+");
    }

    /**
     * @param number
     *            already in international form, e.g. 256785154434
     */
    public Result send(final String number, final String text) {
        if (!isConfigured()) {
            return new Result(false, "Racine SMS account not configured (RACINE_SMS_URL / RACINE_SMS_USERNAME)");
        }
        final SmsNotificationData payload = new SmsNotificationData(method, new SmsUserData(username, password),
                List.of(new SmsMessageData(number, text, senderId)));
        final Request request = new Request.Builder().url(url).post(RequestBody.create(FORM, GSON.toJson(payload))).build();
        try (Response response = client.newCall(request).execute()) {
            final String body = response.body() == null ? "" : response.body().string();
            final boolean accepted = response.isSuccessful() && SMSNotificationWritePlatformServiceImpl.isGatewayAccepted(body);
            if (!accepted) {
                log.warn("SMS gateway refused a subscription reminder (HTTP {}): {}", response.code(), StringUtils.abbreviate(body, 300));
            }
            return new Result(accepted, StringUtils.abbreviate("HTTP " + response.code() + " " + body, 900));
        } catch (Exception e) {
            log.warn("Could not reach the SMS gateway for a subscription reminder: {}", e.getMessage());
            return new Result(false, StringUtils.abbreviate("Could not reach the SMS gateway: " + e.getMessage(), 900));
        }
    }
}
