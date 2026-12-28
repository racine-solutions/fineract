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

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.racine.subscription.data.SubscriptionDetailsData;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.ReminderKind;
import org.apache.fineract.racine.subscription.domain.SubscriptionPlan;
import org.springframework.web.util.HtmlUtils;

/**
 * The words of each reminder: a short SMS and an HTML email. Pure, so the wording can be tested without sending
 * anything.
 */
public final class SubscriptionReminderMessages {

    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private static final String BLUE = "#1565c0";
    private static final String AMBER = "#b26a00";
    private static final String RED = "#c62828";
    private static final String GREEN = "#2e7d32";

    /**
     * Everything a reminder may mention.
     *
     * @param payment
     *            the payment a NEW_SUBSCRIPTION confirmation is about; null for the other kinds
     * @param contactNames
     *            names to greet in the email
     */
    public record Context(String institution, SubscriptionStatusData status, SubscriptionDetailsData.Renewal renewal,
            SubscriptionDetailsData.Payment payment, List<String> contactNames, LocalDate today) {
    }

    /** An email ready to send. */
    public record Email(String subject, String html) {
    }

    private SubscriptionReminderMessages() {}

    /** One SMS, kept short enough for a single message where the institution's name allows. */
    public static String sms(final ReminderKind kind, final Context c) {
        final String inst = c.institution();
        final String help = helpSuffix(c.renewal());
        final SubscriptionStatusData s = c.status();
        return switch (kind) {
            case NEW_SUBSCRIPTION -> "RacinePay: " + money(c.payment().amount(), c.payment().currency()) + " received for " + inst
                    + ". Covered " + date(c.payment().periodStart()) + " to " + date(c.payment().periodEnd()) + ". "
                    + (c.payment().owesBalance() ? "Balance " + money(c.payment().balance(), c.payment().currency()) + " still due."
                            : "Next payment due " + date(c.payment().periodEnd().plusDays(1)) + ".");
            case DUE_DATE -> s.graceDays() > 0
                    ? "RacinePay: " + inst + " subscription was due today. " + payBy(c.renewal()) + " by " + date(s.graceEndsOn())
                            + " to avoid " + (readOnly(s) ? "read-only mode" : "sign-in being paused") + "." + help
                    : "RacinePay: " + inst + " subscription was due today. "
                            + (readOnly(s) ? "RacinePay is read-only" : "Sign-in is paused") + " until " + paidPhrase(c.renewal()) + "."
                            + help;
            case GRACE_END ->
                "RacinePay: " + inst + " grace period has ended. " + (readOnly(s) ? "RacinePay is now read-only" : "Sign-in is paused")
                        + ". " + payBy(c.renewal()) + " to restore full access." + help;
            default -> "RacinePay: " + inst + " subscription is due on " + date(s.dueDate()) + ", in " + days(daysLeft(c)) + ". "
                    + payBy(c.renewal()) + " to keep access." + help;
        };
    }

    /** One email to every point of contact. */
    public static Email email(final ReminderKind kind, final Context c) {
        final SubscriptionStatusData s = c.status();
        final String inst = c.institution();
        return switch (kind) {
            case NEW_SUBSCRIPTION -> {
                final SubscriptionDetailsData.Payment p = c.payment();
                final LocalDate next = p.periodEnd().plusDays(1);
                yield new Email("Payment received: RacinePay covered until " + date(p.periodEnd()), layout(GREEN, "Payment received.",
                        "Covered until " + date(p.periodEnd()) + ".", c,
                        esc("Thank you. We have received " + money(p.amount(), p.currency()) + " for " + inst
                                + "'s RacinePay subscription. It covers " + date(p.periodStart()) + " to " + date(p.periodEnd()) + ".")
                                + (p.owesBalance()
                                        ? " A balance of <strong>" + esc(money(p.balance(), p.currency())) + "</strong> is still due."
                                        : " The next payment is due on <strong>" + esc(date(next)) + "</strong>."),
                        rows(p.owesBalance() && p.amountDue() != null ? row("Subscription price", money(p.amountDue(), p.currency())) : "",
                                row("Amount paid", money(p.amount(), p.currency())),
                                p.owesBalance() ? row("Balance due", money(p.balance(), p.currency())) : "",
                                row("Period covered", date(p.periodStart()) + " – " + date(p.periodEnd())),
                                row("Next payment due", date(next)))));
            }
            case DUE_DATE -> new Email("RacinePay subscription due today",
                    layout(RED, "Payment due today.", inst + "'s subscription was due on " + date(s.dueDate()) + ".", c,
                            s.graceDays() > 0
                                    ? "Everything keeps working until " + esc(date(s.graceEndsOn())) + ". From "
                                            + esc(date(s.restrictedFrom())) + ", " + esc(action(s)) + "."
                                    : "From today, " + esc(action(s)) + ".",
                            renewalRows(c)));
            case GRACE_END -> new Email(readOnly(s) ? "RacinePay is now read-only for " + inst : "RacinePay sign-in paused for " + inst,
                    layout(RED, "Grace period ended.", inst + "'s subscription was due on " + date(s.dueDate()) + ".", c,
                            "From today, " + esc(action(s)) + ".", renewalRows(c)));
            default -> {
                final long left = daysLeft(c);
                yield new Email("Action needed: RacinePay subscription due in " + days(left),
                        layout(left > 14 ? BLUE : left > 7 ? AMBER : RED, days(left) + " left.",
                                inst + "'s subscription is due on " + date(s.dueDate()) + ".", c,
                                esc(inst) + "'s RacinePay subscription covers you until <strong>" + esc(date(s.coveredUntil()))
                                        + "</strong>. Please renew before <strong>" + esc(date(s.dueDate())) + "</strong>. "
                                        + esc(consequence(s)),
                                renewalRows(c)));
            }
        };
    }

    /** What happens once the due date has passed, for a reminder sent ahead of it. */
    static String consequence(final SubscriptionStatusData s) {
        if (s.graceDays() > 0) {
            return "After that date everything keeps working until " + date(s.graceEndsOn()) + ". From " + date(s.restrictedFrom()) + ", "
                    + action(s) + ".";
        }
        return "From that date, " + action(s) + ".";
    }

    static String action(final SubscriptionStatusData s) {
        return readOnly(s)
                ? "RacinePay becomes read-only: staff can view records and run reports but can't post transactions or make changes until the payment is received"
                : "staff and members won't be able to sign in until the payment is received";
    }

    private static String layout(final String colour, final String headline, final String subline, final Context c,
            final String paragraphHtml, final String detailsHtml) {
        final String greeting = c.contactNames() == null || c.contactNames().isEmpty() ? "Hello,"
                : "Dear " + esc(joinNames(c.contactNames())) + ",";
        final SubscriptionDetailsData.Renewal r = c.renewal();
        final StringBuilder help = new StringBuilder();
        if (r != null && (StringUtils.isNotBlank(r.supportEmail()) || StringUtils.isNotBlank(r.supportPhone()))) {
            help.append("<p style=\"margin:16px 0 0\">Questions? ")
                    .append(esc(StringUtils.defaultIfBlank(r.supportName(), "Racine Solutions")));
            if (StringUtils.isNotBlank(r.supportEmail())) {
                help.append(", ").append(esc(r.supportEmail()));
            }
            if (StringUtils.isNotBlank(r.supportPhone())) {
                help.append(", ").append(esc(r.supportPhone()));
            }
            help.append(".</p>");
        }
        return "<div style=\"font-family:Arial,Helvetica,sans-serif;max-width:560px;margin:0 auto;color:#1f2933;font-size:15px;line-height:1.5\">"
                + "<div style=\"background:" + colour + ";color:#ffffff;padding:16px 20px;border-radius:8px 8px 0 0\">"
                + "<div style=\"font-size:13px;opacity:0.85\">RacinePay</div>" + "<div style=\"font-size:22px;font-weight:bold\">"
                + esc(headline) + "</div><div>" + esc(subline) + "</div></div>"
                + "<div style=\"padding:20px;border:1px solid #e4e7eb;border-top:0;border-radius:0 0 8px 8px\">"
                + "<p style=\"margin:0 0 12px\">" + greeting + "</p><p style=\"margin:0 0 16px\">" + paragraphHtml + "</p>" + detailsHtml
                + help
                + "<p style=\"margin:20px 0 0;font-size:12px;color:#7b8794\">You receive this because you are a point of contact for "
                + esc(c.institution()) + " on RacinePay.</p></div></div>";
    }

    private static String renewalRows(final Context c) {
        final SubscriptionDetailsData.Renewal r = c.renewal();
        final SubscriptionStatusData s = c.status();
        return rows(row("Plan", s.plan() == SubscriptionPlan.MONTHLY ? "Monthly" : "Annual"),
                r == null || r.amount() == null ? "" : row("Amount due", money(r.amount(), r.currency())),
                row("Due date", date(s.dueDate())), r == null || StringUtils.isBlank(r.payTo()) ? "" : row("How to pay", r.payTo()));
    }

    private static String rows(final String... rows) {
        return "<table style=\"border-collapse:collapse;width:100%\">" + String.join("", rows) + "</table>";
    }

    private static String row(final String label, final String value) {
        return "<tr><td style=\"padding:6px 0;color:#52606d;width:40%\">" + esc(label)
                + "</td><td style=\"padding:6px 0;font-weight:bold\">" + esc(value) + "</td></tr>";
    }

    private static boolean readOnly(final SubscriptionStatusData s) {
        return s.onExpiry() == ExpiryAction.READ_ONLY;
    }

    /** Days to the due date as of today; the planned number when sent on time, fewer when caught up late. */
    private static long daysLeft(final Context c) {
        return Math.max(1, ChronoUnit.DAYS.between(c.today(), c.status().dueDate()));
    }

    private static String payBy(final SubscriptionDetailsData.Renewal r) {
        return r == null || r.amount() == null ? "Renew" : "Pay " + money(r.amount(), r.currency());
    }

    private static String paidPhrase(final SubscriptionDetailsData.Renewal r) {
        return r == null || r.amount() == null ? "it is renewed" : money(r.amount(), r.currency()) + " is paid";
    }

    private static String helpSuffix(final SubscriptionDetailsData.Renewal r) {
        return r == null || StringUtils.isBlank(r.supportPhone()) ? "" : " Help: " + r.supportPhone().trim();
    }

    static String days(final long n) {
        return n == 1 ? "1 day" : n + " days";
    }

    static String date(final LocalDate d) {
        return d == null ? "" : DATE.format(d);
    }

    static String money(final BigDecimal amount, final String currency) {
        if (amount == null) {
            return "";
        }
        final DecimalFormat format = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.ENGLISH));
        return (StringUtils.isBlank(currency) ? "" : currency.trim() + " ") + format.format(amount);
    }

    static String joinNames(final List<String> names) {
        final List<String> clean = names.stream().filter(StringUtils::isNotBlank).map(String::trim).distinct().toList();
        if (clean.size() <= 1) {
            return clean.isEmpty() ? "" : clean.get(0);
        }
        return String.join(", ", clean.subList(0, clean.size() - 1)) + " and " + clean.get(clean.size() - 1);
    }

    private static String esc(final String text) {
        return HtmlUtils.htmlEscape(StringUtils.defaultString(text));
    }
}
