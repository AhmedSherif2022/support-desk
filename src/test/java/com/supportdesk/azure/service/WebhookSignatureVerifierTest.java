package com.supportdesk.azure.service;

import com.supportdesk.azure.config.AzureDevOpsProperties;
import com.supportdesk.azure.config.AzureDevOpsProperties.Mode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** E5-S4: only a request with the right secret or the right HMAC gets in. */
class WebhookSignatureVerifierTest
{
    private static final String BODY = "{\"resource\":{\"workItemId\":70001,\"rev\":2}}";

    private static WebhookSignatureVerifier with(String secret)
    {
        return new WebhookSignatureVerifier(new AzureDevOpsProperties(Mode.FAKE, null, null, "Bug", null,
                "http://localhost:4200", "token-secret", secret, null));
    }

    @Test
    void acceptsTheCorrectHmacWithOrWithoutThePrefix()
    {
        String sig = WebhookSignatureVerifier.sign(BODY, "s3cret");
        assertThat(with("s3cret").verify(BODY, sig, null)).isTrue();
        assertThat(with("s3cret").verify(BODY, "sha256=" + sig, null)).isTrue();
    }

    @Test
    void acceptsTheSharedSecretHeader()
    {
        assertThat(with("s3cret").verify(BODY, null, "s3cret")).isTrue();
    }

    @Test
    void rejectsAWrongTamperedOrMissingProof()
    {
        String sig = WebhookSignatureVerifier.sign(BODY, "s3cret");
        assertThat(with("s3cret").verify(BODY + " ", sig, null)).isFalse();        // body changed
        assertThat(with("s3cret").verify(BODY, WebhookSignatureVerifier.sign(BODY, "other"), null)).isFalse();
        assertThat(with("s3cret").verify(BODY, null, "wrong")).isFalse();
        assertThat(with("s3cret").verify(BODY, null, null)).isFalse();
    }

    @Test
    void noSecretConfiguredRejectsEverything()
    {
        assertThat(with("").verify(BODY, WebhookSignatureVerifier.sign(BODY, "x"), "")).isFalse();
        assertThat(with(null).verify(BODY, null, "anything")).isFalse();
    }
}
