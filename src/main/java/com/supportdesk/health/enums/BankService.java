package com.supportdesk.health.enums;

import com.supportdesk.customer.enums.Platform;
import com.supportdesk.ticket.entity.TicketCategory;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The bank services the home panel always lists. AUTH, OTP, PAYMENTS, CARDS and TRANSFERS appear on MOBILE and on WEB;
 * MOBILE_APP (the app itself crashing) only on MOBILE.
 * <p>
 * Names match {@code detected_error_event.service} (AUTH, not the ticket category AUTHENTICATION). Ticket categories
 * reach a row through {@link #forCategory(TicketCategory)}: a sub-category counts under its top category, and the
 * top categories whose code is not a service name are mapped here (AUTHENTICATION → AUTH). OTP has its own row.
 * A service with no problem still appears, as OPERATIONAL.
 */
public enum BankService
{
    AUTH(Platform.MOBILE, Platform.WEB),
    OTP(Platform.MOBILE, Platform.WEB),
    PAYMENTS(Platform.MOBILE, Platform.WEB),
    CARDS(Platform.MOBILE, Platform.WEB),
    TRANSFERS(Platform.MOBILE, Platform.WEB),
    MOBILE_APP(Platform.MOBILE);

    /** Names that mean one of the services: top ticket categories and older incident service names. */
    private static final Map<String, BankService> ALIASES = Map.of(
            "AUTHENTICATION", AUTH,
            "LOGIN", AUTH,
            "APP", MOBILE_APP);

    private final List<Platform> platforms;

    BankService(Platform... platforms)
    {
        this.platforms = List.of(platforms);
    }

    /** The platforms this service has a row on. */
    public List<Platform> platforms()
    {
        return platforms;
    }

    public boolean shownOn(Platform platform)
    {
        return platforms.contains(platform);
    }

    /**
     * The service a name stands for, in upper case: a service name itself, or one of its aliases (AUTHENTICATION,
     * LOGIN → AUTH). Any other name comes back upper-cased as it is, and has no row.
     */
    public static String normalize(String service)
    {
        if (service == null) {
            return "";
        }
        String upper = service.trim().toUpperCase(Locale.ROOT);
        BankService alias = ALIASES.get(upper);
        return alias != null ? alias.name() : upper;
    }

    /** The service a ticket category counts under: its top category, mapped by {@link #normalize(String)}. */
    public static String forCategory(TicketCategory category)
    {
        TicketCategory top = category.getParent() == null ? category : category.getParent();
        return normalize(top.getCode());
    }

    public static boolean known(String service)
    {
        if (service == null) {
            return false;
        }
        for (BankService value : values()) {
            if (value.name().equals(service)) {
                return true;
            }
        }
        return false;
    }

    /** True when the service has a row on that platform (MOBILE_APP has no WEB row). */
    public static boolean shown(String service, Platform platform)
    {
        return known(service) && valueOf(service).shownOn(platform);
    }
}
