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
import com.google.gson.GsonBuilder;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.infrastructure.core.domain.FineractPlatformTenant;
import org.apache.fineract.infrastructure.core.service.ThreadLocalContextUtil;
import org.apache.fineract.racine.subscription.data.SubscriptionDetailsData;
import org.apache.fineract.racine.subscription.data.SubscriptionStatusData;
import org.apache.fineract.racine.subscription.domain.ExpiryAction;
import org.apache.fineract.racine.subscription.domain.SubscriptionLevel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;

/**
 * Decides whether a request may go ahead once the tenant's subscription has expired and any grace period is over. With
 * "Block all sign-ins" every request is refused, sign-in included. With "Read-only access" staff can still sign in and
 * look, but any change is refused with a message that names it. The BackOffice push always goes through, so a renewal
 * lifts the restriction as soon as it arrives.
 */
@Slf4j
@Component
public class SubscriptionGate {

    public static final String EXPIRED = "error.msg.subscription.expired";
    public static final String READ_ONLY = "error.msg.subscription.read.only";

    /** How long a tenant's status is reused before it is read again; a push clears it at once. */
    static final long CACHE_MILLIS = 60_000;

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final AntPathMatcher PATHS = new AntPathMatcher();

    /** Always allowed: how a renewal arrives, and Brevo reporting email deliveries. */
    private static final List<String> ALWAYS = List.of("/api/*/racine/subscription/sync", "/api/*/comm/webhooks/**");

    /** Changes still allowed in read-only mode, as "METHOD path"; * as the method means any. */
    private static final List<String[]> READ_ONLY_ALLOWED = List.of(new String[] { "POST", "/api/*/authentication" },
            new String[] { "POST", "/api/*/authentication/**" }, new String[] { "*", "/api/*/twofactor" },
            new String[] { "*", "/api/*/twofactor/**" }, new String[] { "PUT", "/api/*/users/*/pwd" },
            new String[] { "PUT", "/api/*/releasenote/viewed" }, new String[] { "PUT", "/api/*/notifications" },
            new String[] { "POST", "/api/*/search/advance" },
            // Self-service members in read-only mode are out of scope for RPAY-149
            new String[] { "*", "/api/*/self/**" });

    /** What the filter sends back instead of running the request. */
    public record Refusal(int status, String body) {
    }

    private record Cached(SubscriptionStatusData status, long loadedAt) {
    }

    private final SubscriptionReadService readService;
    private final boolean enabled;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private Clock clock = Clock.systemUTC();

    @Autowired
    public SubscriptionGate(final SubscriptionReadService readService,
            @Value("${racine.subscription.enforcement.enabled:false}") final boolean enabled) {
        this.readService = readService;
        this.enabled = enabled;
        log.info("RacinePay subscription enforcement is {}", enabled ? "on" : "off (set RACINE_SUBSCRIPTION_ENFORCEMENT_ENABLED=true)");
    }

    SubscriptionGate(final SubscriptionReadService readService, final boolean enabled, final Clock clock) {
        this(readService, enabled);
        this.clock = clock;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** Forget the tenant's cached status, e.g. after a push, so a renewal takes effect on the next request. */
    public void evict(final String tenantIdentifier) {
        if (tenantIdentifier != null) {
            cache.remove(tenantIdentifier);
        }
    }

    /** Empty when the request may go ahead. */
    public Optional<Refusal> check(final HttpServletRequest request) {
        if (!enabled) {
            return Optional.empty();
        }
        final FineractPlatformTenant tenant = tenant();
        if (tenant == null) {
            return Optional.empty();
        }
        final String path = path(request);
        final String method = request.getMethod().toUpperCase(Locale.ROOT);
        if ("OPTIONS".equals(method) || matchesAny(ALWAYS, path)) {
            return Optional.empty();
        }
        final SubscriptionStatusData status = status(tenant.getTenantIdentifier());
        if (status == null || status.level() != SubscriptionLevel.EXPIRED) {
            return Optional.empty();
        }
        if (status.onExpiry() == ExpiryAction.READ_ONLY) {
            if ("GET".equals(method) || "HEAD".equals(method) || readOnlyAllowed(method, path)) {
                return Optional.empty();
            }
            // /api/v1/loans/12/transactions -> loans/12/transactions
            final String resourcePath = path.replaceFirst("^/api/[^/]+/", "");
            final String action = SubscriptionBlockedAction.describe(method, resourcePath, request.getParameter("command"));
            return Optional.of(refusal(READ_ONLY, readOnlyMessage(action, tenant, status), action, tenant, status));
        }
        return Optional.of(refusal(EXPIRED, expiredMessage(tenant, status), null, tenant, status));
    }

    /**
     * Status for this tenant, read at most once a minute. A failed read lets requests through: never lock people out by
     * mistake.
     */
    private SubscriptionStatusData status(final String tenantIdentifier) {
        final long now = clock.millis();
        final Cached cached = cache.get(tenantIdentifier);
        if (cached != null && now - cached.loadedAt() < CACHE_MILLIS) {
            return cached.status();
        }
        try {
            final SubscriptionStatusData status = readService.status();
            cache.put(tenantIdentifier, new Cached(status, now));
            return status;
        } catch (RuntimeException e) {
            log.warn("Could not read the subscription status for {}; letting the request through: {}", tenantIdentifier, e.getMessage());
            return null;
        }
    }

    String readOnlyMessage(final String action, final FineractPlatformTenant tenant, final SubscriptionStatusData status) {
        return "You can't " + action + " right now. " + possessive(tenant) + " RacinePay subscription expired on " + date(status)
                + ", so RacinePay is in read-only mode: you can view records and run reports, but you can't post transactions, "
                + "create or approve loans, or change any records until the subscription is renewed. Please contact your administrator.";
    }

    String expiredMessage(final FineractPlatformTenant tenant, final SubscriptionStatusData status) {
        String phone = null;
        try {
            final SubscriptionDetailsData.Renewal renewal = readService.details().renewal();
            phone = renewal == null ? null : StringUtils.trimToNull(renewal.supportPhone());
        } catch (RuntimeException e) {
            log.debug("No renewal details for the expired message: {}", e.getMessage());
        }
        return possessive(tenant) + " RacinePay subscription expired on " + date(status)
                + ". Sign-in is paused for all users until it is renewed. Contact Racine Solutions"
                + (phone == null ? " on the number your administrator holds." : " on " + phone + ".");
    }

    private static Refusal refusal(final String code, final String message, final String action, final FineractPlatformTenant tenant,
            final SubscriptionStatusData status) {
        final List<String> params = action == null ? List.of(name(tenant), date(status)) : List.of(action, name(tenant), date(status));
        final Map<String, Object> error = new LinkedHashMap<>();
        error.put("developerMessage", message);
        error.put("defaultUserMessage", message);
        error.put("userMessageGlobalisationCode", code);
        error.put("parameterName", "subscription");
        error.put("args", params.stream().map(p -> Map.of("value", p)).toList());
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("developerMessage", message);
        body.put("httpStatusCode", "403");
        body.put("defaultUserMessage", message);
        body.put("userMessageGlobalisationCode", code);
        body.put("userMessageGlobalisationParameters", params);
        body.put("errors", List.of(error));
        return new Refusal(403, GSON.toJson(body));
    }

    private static boolean readOnlyAllowed(final String method, final String path) {
        return READ_ONLY_ALLOWED.stream().anyMatch(rule -> ("*".equals(rule[0]) || rule[0].equals(method)) && PATHS.match(rule[1], path));
    }

    private static boolean matchesAny(final List<String> patterns, final String path) {
        return patterns.stream().anyMatch(p -> PATHS.match(p, path));
    }

    /** The request path without the context path, e.g. /api/v1/loans/12/transactions. */
    static String path(final HttpServletRequest request) {
        final String uri = StringUtils.defaultString(request.getRequestURI());
        final String context = StringUtils.defaultString(request.getContextPath());
        final String path = uri.startsWith(context) ? uri.substring(context.length()) : uri;
        return path.isEmpty() ? "/" : path;
    }

    private static FineractPlatformTenant tenant() {
        try {
            return ThreadLocalContextUtil.getTenant();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String name(final FineractPlatformTenant tenant) {
        return StringUtils.defaultIfBlank(tenant.getName(), tenant.getTenantIdentifier());
    }

    private static String possessive(final FineractPlatformTenant tenant) {
        final String name = name(tenant);
        return name.endsWith("s") ? name + "'" : name + "'s";
    }

    private static String date(final SubscriptionStatusData status) {
        return SubscriptionReminderMessages.date(status.dueDate());
    }
}
