package com.supportdesk.azure.service;

import com.supportdesk.customer.entity.Customer;

import java.util.regex.Pattern;

/**
 * E5-S1: free text typed by agents (ticket title, description, escalation reason) may contain personal data. Before
 * anything goes to Azure DevOps, CIFs, 14-digit national IDs, Egyptian mobile numbers and the customer's name are
 * replaced with placeholders. With the ticket's customer, that customer's own CIF, national ID and mobile go too,
 * however the agent spaced or dashed them ("2880 3031 2345 69", "010-0123-4567", "cif 100 101").
 */
public final class PersonalDataScrubber
{
    private static final Pattern CIF = Pattern.compile("(?i)\\bCIF\\s*-?\\s*\\d+\\b");
    private static final Pattern NATIONAL_ID = Pattern.compile("(?<!\\d)\\d{14}(?!\\d)");
    private static final Pattern MOBILE = Pattern.compile("(?<![\\d+])(?:\\+?20|0)1\\d{9}(?!\\d)");

    private static final String SEPARATOR = "[\\s-]*";
    private static final String CIF_PREFIX = "(?:(?i:CIF)" + SEPARATOR + ")?";
    private static final String MOBILE_PREFIX = "(?:\\+?2" + SEPARATOR + "0" + SEPARATOR + "|0" + SEPARATOR + ")?";

    private PersonalDataScrubber()
    {
    }

    /** {@link #scrub(String, String)} plus the customer's own CIF, national ID and mobile in any spacing. */
    public static String scrub(String text, Customer customer)
    {
        if (text == null || customer == null) {
            return scrub(text, customer == null ? null : customer.getFullName());
        }
        String out = removeOwn(text, customer.getNationalId(), "", "[national ID removed]");
        String mobile = customer.getMobile() == null ? null : customer.getMobile().replaceAll("\\D", "");
        out = removeOwn(out, mobile == null || mobile.length() < 10 ? mobile : mobile.substring(mobile.length() - 10),
                MOBILE_PREFIX, "[mobile removed]");
        out = removeOwn(out, customer.getCif(), CIF_PREFIX, "[CIF removed]");
        return scrub(out, customer.getFullName());
    }

    /** The value's digits with any spaces or dashes between them, after an optional prefix. */
    private static String removeOwn(String text, String value, String prefix, String placeholder)
    {
        String digits = value == null ? "" : value.replaceAll("\\D", "");
        if (digits.length() < 6) {                    // too short to tell apart from ordinary numbers
            return text;
        }
        String spaced = String.join(SEPARATOR, digits.split(""));
        return Pattern.compile("(?<!\\d)" + prefix + spaced + "(?!\\d)").matcher(text).replaceAll(placeholder);
    }

    /** @param customerName the customer's full name, also removed (case-insensitive); may be null */
    public static String scrub(String text, String customerName)
    {
        if (text == null) {
            return null;
        }
        String out = NATIONAL_ID.matcher(text).replaceAll("[national ID removed]");
        out = MOBILE.matcher(out).replaceAll("[mobile removed]");
        out = CIF.matcher(out).replaceAll("[CIF removed]");
        if (customerName != null && !customerName.isBlank()) {
            out = Pattern.compile(Pattern.quote(customerName.trim()), Pattern.CASE_INSENSITIVE)
                    .matcher(out).replaceAll("[customer]");
        }
        return out;
    }
}
