package com.supportdesk.azure.service;

import com.supportdesk.azure.config.AzureDevOpsProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * E5-S4: proves a webhook is ours. The secret is AZURE_WEBHOOK_SECRET (a Railway variable, never in git or logs).
 * Two ways in, both compared in constant time:
 * <ol>
 *   <li>{@code X-Portal-Signature}: hex HMAC-SHA256 of the raw body, optionally prefixed {@code sha256=};</li>
 *   <li>{@code X-Portal-Secret}: the secret itself. Azure DevOps service hooks cannot compute an HMAC, but they can
 *       send a fixed custom HTTP header, so this is what the real hook uses.</li>
 * </ol>
 * No secret configured = everything is rejected.
 */
@Component
@RequiredArgsConstructor
public class WebhookSignatureVerifier
{
    private final AzureDevOpsProperties props;

    public boolean verify(String rawBody, String signatureHeader, String secretHeader)
    {
        String secret = props.webhookSecret();
        if (secret == null || secret.isBlank()) {
            return false;
        }
        if (secretHeader != null && same(secretHeader, secret)) {
            return true;
        }
        if (signatureHeader == null || rawBody == null) {
            return false;
        }
        String given = signatureHeader.startsWith("sha256=") ? signatureHeader.substring(7) : signatureHeader;
        return same(given.trim().toLowerCase(), sign(rawBody, secret));
    }

    /** Hex HMAC-SHA256 of the body. Public so tests (and a curl script) can sign a sample event. */
    public static String sign(String body, String secret)
    {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            StringBuilder hex = new StringBuilder();
            for (byte b : mac.doFinal(body.getBytes(StandardCharsets.UTF_8))) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot compute the webhook signature", e);
        }
    }

    private static boolean same(String a, String b)
    {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
