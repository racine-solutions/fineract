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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.racine.subscription.data.SubscriptionDetailsData;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.PaidPeriod;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class SubscriptionGateTest {

    private final SubscriptionReadService readService = mock(SubscriptionReadService.class);

    @BeforeEach
    void tenant() {
        ThreadLocalContextUtil.setTenant(new FineractPlatformTenant(1L, "examplesacco", "Example Sacco", "Africa/Kampala", null));
    }

    @AfterEach
    void reset() {
        ThreadLocalContextUtil.reset();
    }

    private void status(final String today, final ExpiryAction action, final int graceDays) {
        final SubscriptionStatusData status = SubscriptionStatusCalculator.calculate(
                List.of(new PaidPeriod(LocalDate.parse("2026-01-15"), LocalDate.parse("2027-01-14"), SubscriptionPlan.ANNUALLY)), action,
                graceDays, LocalDate.parse(today), null);
        when(readService.status()).thenReturn(status);
        when(readService.details()).thenReturn(new SubscriptionDetailsData(status, List.of(), List.of(),
                new SubscriptionDetailsData.Renewal(BigDecimal.TEN, "UGX", null, null, null, "0700 000 000")));
    }

    private static MockHttpServletRequest request(final String method, final String path, final String command) {
        final MockHttpServletRequest request = new MockHttpServletRequest(method, "/fineract-provider" + path);
        request.setContextPath("/fineract-provider");
        if (command != null) {
            request.setParameter("command", command);
        }
        return request;
    }

    private Optional<SubscriptionGate.Refusal> check(final String method, final String path, final String command) {
        return new SubscriptionGate(readService, true).check(request(method, path, command));
    }

    @Test
    void blockAllRefusesSignInAndEverythingElse() {
        status("2027-01-20", ExpiryAction.BLOCK_ALL, 0);
        final Optional<SubscriptionGate.Refusal> login = check("POST", "/api/v1/authentication", null);
        assertThat(login).isPresent();
        assertThat(login.get().status()).isEqualTo(403);
        assertThat(login.get().body()).contains(SubscriptionGate.EXPIRED)
                .contains("Example Sacco's RacinePay subscription expired on 15 Jan 2027. Sign-in is paused for all users")
                .contains("on 0700 000 000");
        assertThat(check("GET", "/api/v1/clients", null)).isPresent();
        assertThat(check("POST", "/api/v1/self/authentication", null)).isPresent();
    }

    @Test
    void theBackOfficePushAlwaysGetsThroughSoARenewalCanLiftTheBlock() {
        status("2027-01-20", ExpiryAction.BLOCK_ALL, 0);
        assertThat(check("POST", "/api/v1/racine/subscription/sync", null)).isEmpty();
        assertThat(check("POST", "/api/v1/comm/webhooks/brevo", null)).isEmpty();
        assertThat(check("OPTIONS", "/api/v1/clients", null)).isEmpty();
    }

    @Test
    void readOnlyLetsStaffSignInAndLookButNotChangeAnything() {
        status("2027-01-20", ExpiryAction.READ_ONLY, 0);
        assertThat(check("POST", "/api/v1/authentication", null)).isEmpty();
        assertThat(check("GET", "/api/v1/loans/12", null)).isEmpty();
        assertThat(check("POST", "/api/v1/search/advance", null)).isEmpty();
        assertThat(check("PUT", "/api/v1/users/3/pwd", null)).isEmpty();
        assertThat(check("PUT", "/api/v1/releasenote/viewed", null)).isEmpty();
        assertThat(check("POST", "/api/v1/self/savingsaccounts/1/transactions", null)).isEmpty();

        final Optional<SubscriptionGate.Refusal> repayment = check("POST", "/api/v1/loans/12/transactions", "repayment");
        assertThat(repayment).isPresent();
        assertThat(repayment.get().body()).contains(SubscriptionGate.READ_ONLY).contains("You can't post a loan repayment right now.")
                .contains("Example Sacco's RacinePay subscription expired on 15 Jan 2027, so RacinePay is in read-only mode");
        assertThat(check("DELETE", "/api/v1/clients/4", null)).isPresent();
    }

    @Test
    void nothingIsBlockedDuringGraceOrBeforeTheDueDate() {
        status("2027-01-20", ExpiryAction.BLOCK_ALL, 7);
        assertThat(check("POST", "/api/v1/loans/12/transactions", "repayment")).isEmpty();
        status("2027-01-10", ExpiryAction.BLOCK_ALL, 0);
        assertThat(check("POST", "/api/v1/authentication", null)).isEmpty();
    }

    @Test
    void nothingIsBlockedWhileEnforcementIsOffOrNoSubscriptionArrived() {
        status("2027-01-20", ExpiryAction.BLOCK_ALL, 0);
        assertThat(new SubscriptionGate(readService, false).check(request("POST", "/api/v1/authentication", null))).isEmpty();
        when(readService.status()).thenReturn(SubscriptionStatusData.unknown(ExpiryAction.BLOCK_ALL, 0, null));
        assertThat(check("POST", "/api/v1/authentication", null)).isEmpty();
    }

    @Test
    void readsTheStatusAtMostOnceAMinuteUntilAPushClearsIt() {
        status("2027-01-20", ExpiryAction.READ_ONLY, 0);
        final Clock clock = Clock.fixed(Instant.parse("2027-01-20T08:00:00Z"), ZoneOffset.UTC);
        final SubscriptionGate gate = new SubscriptionGate(readService, true, clock);
        gate.check(request("GET", "/api/v1/clients", null));
        gate.check(request("GET", "/api/v1/loans", null));
        verify(readService, times(1)).status();
        gate.evict("examplesacco");
        gate.check(request("GET", "/api/v1/clients", null));
        verify(readService, times(2)).status();
    }

    @Test
    void aFailedStatusReadNeverLocksPeopleOut() {
        when(readService.status()).thenThrow(new IllegalStateException("database down"));
        assertThat(check("POST", "/api/v1/authentication", null)).isEmpty();
    }
}
