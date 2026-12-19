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

import java.util.Locale;
import org.apache.commons.lang3.StringUtils;

/**
 * Names, in a few words, what a refused request was trying to do, so the read-only message can say "You can't post a
 * loan repayment" rather than "Access denied". Pure, so it can be tested without a server.
 */
public final class SubscriptionBlockedAction {

    private SubscriptionBlockedAction() {}

    /**
     * @param method
     *            HTTP method
     * @param path
     *            the path after the API version, e.g. loans/12/transactions
     * @param command
     *            the request's ?command= value, may be null
     */
    public static String describe(final String method, final String path, final String command) {
        final String[] parts = StringUtils.strip(StringUtils.defaultString(path), "/").toLowerCase(Locale.ROOT).split("/");
        final String resource = parts[0];
        final boolean onOne = parts.length >= 2;
        final boolean transactions = parts.length >= 3 && "transactions".equals(parts[2]);
        final String cmd = StringUtils.defaultString(command).toLowerCase(Locale.ROOT);
        final String verb = StringUtils.defaultString(method).toUpperCase(Locale.ROOT);

        switch (resource) {
            case "loans":
                if (transactions) {
                    return switch (cmd) {
                        case "repayment", "merchantissuedrefund", "payoutrefund", "goodwillcredit" -> "post a loan repayment";
                        case "waiveinterest" -> "waive loan interest";
                        case "writeoff" -> "write off a loan";
                        case "prepayloan", "foreclosure" -> "close a loan early";
                        case "disbursement", "disbursetosavings" -> "disburse a loan";
                        default -> "post a loan transaction";
                    };
                }
                if (onOne && !cmd.isEmpty()) {
                    return switch (cmd) {
                        case "approve" -> "approve a loan";
                        case "disburse", "disbursetosavings" -> "disburse a loan";
                        case "reject" -> "reject a loan application";
                        case "undoapproval", "undodisbursal" -> "undo a loan approval or disbursement";
                        case "withdrawnbyapplicant" -> "withdraw a loan application";
                        default -> "change a loan";
                    };
                }
                return writeVerb(verb, "a loan application", "create a loan application");
            case "savingsaccounts":
                if (transactions) {
                    return switch (cmd) {
                        case "deposit" -> "post a savings deposit";
                        case "withdrawal" -> "post a savings withdrawal";
                        default -> "post a savings transaction";
                    };
                }
                return writeVerb(verb, "a savings account", "open a savings account");
            case "fixeddepositaccounts", "recurringdepositaccounts":
                return transactions ? "post a deposit account transaction" : writeVerb(verb, "a deposit account", "open a deposit account");
            case "shareaccounts":
                return writeVerb(verb, "a share account", "open a share account");
            case "clients":
                if (parts.length >= 3) {
                    return "change a client's records";
                }
                if (onOne && !cmd.isEmpty()) {
                    return "change a client";
                }
                return "PUT".equals(verb) ? "change a client's details" : writeVerb(verb, "a client", "create a client");
            case "groups", "centers":
                return "change a group or center";
            case "journalentries":
                return "post a journal entry";
            case "batches":
                return "post transactions";
            case "accounttransfers", "standinginstructions":
                return "transfer money between accounts";
            case "collectionsheet":
                return "post a collection sheet";
            case "makercheckers":
                return "approve pending changes";
            case "users", "roles", "permissions":
                return "change users or roles";
            case "offices", "staff":
                return "change offices or staff";
            case "loanproducts", "savingsproducts", "fixeddepositproducts", "recurringdepositproducts", "charges", "codes",
                    "configurations", "datatables", "paymenttypes", "glaccounts", "holidays", "workingdays":
                return "change settings";
            default:
                return switch (verb) {
                    case "DELETE" -> "delete records";
                    case "PUT", "PATCH" -> "update records";
                    default -> "save changes";
                };
        }
    }

    private static String writeVerb(final String verb, final String thing, final String create) {
        return switch (verb) {
            case "DELETE" -> "delete " + thing;
            case "PUT", "PATCH" -> "change " + thing;
            default -> create;
        };
    }
}
