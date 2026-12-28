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
package org.apache.fineract.infrastructure.event.sms.service;

import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResult;

public interface SmsAccountCreditWritePlatformService {

    /**
     * Credits the SMS notification account by recording a payment transaction and updating the account balances.
     *
     * <p>
     * The number of SMS units credited is derived as: {@code floor(amount / smsCost)}.
     *
     * @param command
     *            JSON command containing amount, smsCost and an optional note
     * @return {@link CommandProcessingResult} containing the new transaction entity id and changes map
     */
    CommandProcessingResult creditAccount(JsonCommand command);

    /**
     * Corrects a top-up that was captured wrongly. Any of amount, smsCost and note may be sent; the units are worked
     * out again and only the difference is applied to the account. A reversed top-up can't be changed.
     */
    CommandProcessingResult updateCredit(Long transactionId, JsonCommand command);

    /**
     * Takes a top-up back off the account (e.g. credit given on a promise that was never paid). Needs a reason. The
     * balance may go below zero if the units were already used; sending stops until the next top-up covers it.
     */
    CommandProcessingResult reverseCredit(Long transactionId, JsonCommand command);
}
