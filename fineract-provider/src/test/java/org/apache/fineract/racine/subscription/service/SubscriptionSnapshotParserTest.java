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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.apache.fineract.racine.subscription.data.SubscriptionSnapshot;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;
import org.junit.jupiter.api.Test;

class SubscriptionSnapshotParserTest {

    private static final String PUSH = """
            {"tenantCode":"EXSAC","sentAt":"2027-01-03T09:14:02+03:00",
             "expiryPolicy":{"onExpiry":"READ_ONLY","graceDays":7},
             "contacts":[{"role":"PRIMARY","fullName":"Jane Namuli","email":"jane@example-sacco.ug","mobile":"0785154434"}],
             "renewal":{"amount":6000000,"currency":"UGX","payTo":"MTN MoMo 123456","supportPhone":"256700000000"},
             "payments":[
               {"backofficeId":42,"reference":"RCP-2026-0114","amount":6000000,"currency":"UGX","paidOn":"2026-01-12",
                "periodStart":"2026-01-15","periodEnd":"2027-01-14","plan":"ANNUALLY","method":"MOBILE_MONEY","paidBy":"Jane","status":"ACTIVE"},
               {"backofficeId":41,"amount":600000,"periodStart":"2026-01-15","periodEnd":"2026-02-14","plan":"MONTHLY","status":"VOID"}]}
            """;

    @Test
    void readsAFullPush() {
        final SubscriptionSnapshot s = SubscriptionSnapshotParser.parse(PUSH);
        assertThat(s.tenantCode()).isEqualTo("EXSAC");
        assertThat(s.onExpiry()).isEqualTo(ExpiryAction.READ_ONLY);
        assertThat(s.graceDays()).isEqualTo(7);
        assertThat(s.contacts()).singleElement().satisfies(c -> assertThat(c.email()).isEqualTo("jane@example-sacco.ug"));
        assertThat(s.renewal().payTo()).isEqualTo("MTN MoMo 123456");
        assertThat(s.payments()).hasSize(2);
        assertThat(s.payments().get(0).plan()).isEqualTo(SubscriptionPlan.ANNUALLY);
        assertThat(s.payments().get(0).active()).isTrue();
        assertThat(s.payments().get(1).active()).isFalse();
        assertThat(s.payments().get(1).currency()).isEqualTo("UGX");
    }

    @Test
    void aPushFromBeforePartPaymentsCountsEachPaymentAsPaidInFull() {
        final SubscriptionSnapshot.Payment p = SubscriptionSnapshotParser.parse(PUSH).payments().get(0);
        assertThat(p.amountDue()).isEqualByComparingTo("6000000");
        assertThat(p.waivedAmount()).isEqualByComparingTo("0");
        assertThat(p.balance()).isEqualByComparingTo("0");
    }

    @Test
    void readsThePriceWaiverAndBalanceOfAPartPaidSubscription() {
        final SubscriptionSnapshot.Payment p = SubscriptionSnapshotParser.parse("""
                {"payments":[{"backofficeId":9,"amount":1000000,"amountDue":2200000,"waivedAmount":200000,"balance":1000000,
                  "periodStart":"2027-05-09","periodEnd":"2028-05-08","plan":"ANNUALLY"}]}
                """).payments().get(0);
        assertThat(p.amount()).isEqualByComparingTo("1000000");
        assertThat(p.amountDue()).isEqualByComparingTo("2200000");
        assertThat(p.waivedAmount()).isEqualByComparingTo("200000");
        assertThat(p.balance()).isEqualByComparingTo("1000000");
    }

    @Test
    void aMissingBalanceIsWorkedOutFromThePriceAndPayments() {
        final SubscriptionSnapshot.Payment p = SubscriptionSnapshotParser.parse("""
                {"payments":[{"backofficeId":9,"amount":700000,"amountDue":2200000,
                  "periodStart":"2027-05-09","periodEnd":"2028-05-08","plan":"ANNUALLY"}]}
                """).payments().get(0);
        assertThat(p.balance()).isEqualByComparingTo("1500000");
    }

    @Test
    void refusesANegativeBalance() {
        assertThatThrownBy(() -> SubscriptionSnapshotParser
                .parse("""
                        {"payments":[{"backofficeId":9,"amount":1,"balance":-5,"periodStart":"2027-05-09","periodEnd":"2028-05-08","plan":"ANNUALLY"}]}
                        """))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("balance can't be negative");
    }

    @Test
    void missingSettingsFallBackToBlockAllWithNoGrace() {
        final SubscriptionSnapshot s = SubscriptionSnapshotParser.parse("{\"payments\":[]}");
        assertThat(s.onExpiry()).isEqualTo(ExpiryAction.BLOCK_ALL);
        assertThat(s.graceDays()).isZero();
    }

    @Test
    void malformedPushesAreRefusedWhole() {
        assertThatThrownBy(() -> SubscriptionSnapshotParser.parse("not json")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SubscriptionSnapshotParser.parse("{\"expiryPolicy\":{\"graceDays\":120}}"))
                .hasMessageContaining("graceDays");
        assertThatThrownBy(() -> SubscriptionSnapshotParser
                .parse("{\"payments\":[{\"backofficeId\":1,\"amount\":1,\"periodStart\":\"2027-02-01\",\"periodEnd\":\"2027-01-01\","
                        + "\"plan\":\"ANNUALLY\"}]}"))
                .hasMessageContaining("before periodStart");
        assertThatThrownBy(() -> SubscriptionSnapshotParser.parse("{\"expiryPolicy\":{\"onExpiry\":\"DELETE_ALL\"}}"))
                .hasMessageContaining("unknown value");
    }
}
