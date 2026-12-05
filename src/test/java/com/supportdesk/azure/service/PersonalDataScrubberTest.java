package com.supportdesk.azure.service;

import com.supportdesk.customer.entity.Customer;
import com.supportdesk.customer.enums.Segment;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** E5-S1: nothing personal leaves the portal, even when agents type it into free text. */
class PersonalDataScrubberTest
{
    @Test
    void cifNationalIdMobileAndNameAreRemoved()
    {
        String text = "Ahmed Ali (CIF-100101, cif 100101) national ID 28803031234569, mobile 01001234567 "
                + "or +201001234567; ahmed ali called twice.";

        String scrubbed = PersonalDataScrubber.scrub(text, "Ahmed Ali");

        assertThat(scrubbed)
                .doesNotContain("100101", "28803031234569", "01001234567", "+201001234567")
                .doesNotContainIgnoringCase("ahmed ali")
                .contains("[CIF removed]", "[national ID removed]", "[mobile removed]", "[customer]", "called twice");
    }

    @Test
    void theCustomersOwnNumbersAreRemovedHoweverTheyAreSpaced()
    {
        Customer customer = new Customer("CIF-100101", "Ahmed Ali", "28803031234569", "+201001234567",
                LocalDate.of(1988, 3, 3), Segment.RETAIL, "EN");
        String text = "cif 100 101 / 100-101, ID 2880 3031 2345 69, mobile 010-0123-4567 or +20 100 123 4567. "
                + "Transfer TRX-2026-00981 of 1500 EGP failed.";

        String scrubbed = PersonalDataScrubber.scrub(text, customer);

        assertThat(scrubbed.replaceAll("\\D", "")).isEqualTo("202600981" + "1500");   // only the transfer's digits left
        assertThat(scrubbed).contains("[CIF removed] / [CIF removed]", "ID [national ID removed]",
                "mobile [mobile removed] or [mobile removed].", "TRX-2026-00981 of 1500 EGP");
        assertThat(PersonalDataScrubber.scrub(null, customer)).isNull();
    }

    @Test
    void ordinaryTextAndReferencesStay()
    {
        String text = "Transfer TRX-2026-00981 of 1500 EGP failed at 10:42 with ERR_AUTH_503.";

        assertThat(PersonalDataScrubber.scrub(text, "Sara Mahmoud")).isEqualTo(text);
        assertThat(PersonalDataScrubber.scrub(null, "x")).isNull();
    }
}
