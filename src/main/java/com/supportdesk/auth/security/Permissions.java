package com.supportdesk.auth.security;
import com.supportdesk.auth.enums.Role;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;


public final class Permissions
{

    private Permissions()
    {
    }

    public record Rule(String pattern, Set<Role> roles)
    {
        public String[] roleNames()
        {
            return roles.stream().map(Enum::name).toArray(String[]::new);
        }
    }


    // Order matters: Spring uses the FIRST rule that matches, so narrower patterns go above broader ones.
    public static final List<Rule> RULES = List.of(
            new Rule("/api/admin/**",          Set.of(Role.GUIDE_ADMIN)),
            new Rule("/api/library/**",        Set.of(Role.GUIDE_ADMIN, Role.REVIEWER)),
            new Rule("/api/review/tickets/**", Set.of(Role.AGENT, Role.REVIEWER)),
            new Rule("/api/review/**",         Set.of(Role.REVIEWER)),
            new Rule("/api/audit/**",          Set.of(Role.GUIDE_ADMIN, Role.REVIEWER)),
            new Rule("/api/customers/**",      Set.of(Role.AGENT)),
            new Rule("/api/tickets/**",        Set.of(Role.AGENT)),
            new Rule("/api/queue/**",          Set.of(Role.AGENT)),
            new Rule("/api/guides/**",         Set.of(Role.AGENT)),
            new Rule("/api/guide-runs/**",     Set.of(Role.AGENT)),
            new Rule("/api/incidents/**",      Set.of(Role.AGENT)),            // E6-S3: read grouped outages
            new Rule("/api/service-health/**", Set.of(Role.AGENT)),            // bank service status on the home screen
            new Rule("/api/team/**",           Set.of(Role.TEAM_LEADER))       // E9: My team

    );

    public static final List<String> PUBLIC_POST = List.of(
            "/api/auth/login",
            "/api/auth/refresh",
            "/api/integrations/azure/webhook");   // E5-S4: no login; the signature is checked in the controller


    public static final List<String> PUBLIC_ANY = List.of(
            "/",                       // redirects to Swagger UI (RootController)
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/health",                 // E10-S2
            "/error");


    // Lists, not sets: /api/auth/me returns them in this order, so the menu order stays stable.
    private static final Map<Role, List<String>> SCREENS = new EnumMap<>(Map.of(
            Role.AGENT,       List.of("HOME", "CUSTOMER_SEARCH", "MY_TICKETS", "REVIEW_TICKETS", "NOTIFICATIONS"),
            Role.GUIDE_ADMIN, List.of("GUIDE_LIBRARY", "ERROR_RULES", "TRIAGE", "AGENT_FEEDBACK",
                    "GUIDE_ANALYTICS", "AUDIT_LOG", "NOTIFICATIONS"),
            Role.REVIEWER,    List.of("REVIEW_QUEUE", "GUIDE_LIBRARY", "REVIEW_TICKETS", "AUDIT_LOG", "NOTIFICATIONS"),
            Role.TEAM_LEADER, List.of("HOME", "MY_TEAM", "NOTIFICATIONS")));

    public static List<String> screensFor(Role role)
    {
        return SCREENS.getOrDefault(role, List.of());
    }

    public static boolean isAllowed(Rule rule, Role role)
    {
        return rule.roles().contains(role);
    }
}
