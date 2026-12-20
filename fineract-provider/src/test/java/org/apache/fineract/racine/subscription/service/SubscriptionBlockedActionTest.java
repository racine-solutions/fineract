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

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SubscriptionBlockedActionTest {

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = { "POST, loans/12/transactions, repayment, post a loan repayment",
            "POST, loans/12, approve, approve a loan", "POST, loans/12, disburse, disburse a loan",
            "POST, loans, -, create a loan application", "PUT, loans/12, -, change a loan application",
            "POST, savingsaccounts/3/transactions, deposit, post a savings deposit",
            "POST, savingsaccounts/3/transactions, withdrawal, post a savings withdrawal",
            "POST, savingsaccounts, -, open a savings account", "POST, clients, -, create a client",
            "PUT, clients/4, -, change a client's details", "POST, clients/4/identifiers, -, change a client's records",
            "POST, journalentries, -, post a journal entry", "POST, batches, -, post transactions",
            "POST, accounttransfers, -, transfer money between accounts", "PUT, configurations/9, -, change settings",
            "DELETE, somethingnew/1, -, delete records", "POST, somethingnew, -, save changes" })
    void namesWhatWasRefused(final String method, final String path, final String command, final String expected) {
        assertThat(SubscriptionBlockedAction.describe(method, path, command)).isEqualTo(expected);
    }
}
