package com.safar.services.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class VendorInviteMessageTest {

    @Test
    void tentHouseMessageHasItsPitchAndDocsButNoFssai() {
        String m = VendorInviteService.whatsAppMessage("TENT_HOUSE", "Sharon Tent House",
                "https://bhramankaro.com/vendor/onboard/tent-house?invite=abc", List.of("Aadhaar", "PAN"));
        assertThat(m).startsWith("Hi Sharon Tent House — list your tent house on BhramanKaro")
                .contains("https://bhramankaro.com/vendor/onboard/tent-house?invite=abc")
                .contains("You'll need Aadhaar and PAN to publish.")
                .contains("Reply STOP")
                .doesNotContain("FSSAI");
    }

    @Test
    void foodVendorsAreToldAboutFssai() {
        String m = VendorInviteService.whatsAppMessage("COOK", "Ammas Kitchen", "L",
                List.of("Aadhaar", "PAN", "FSSAI licence"));
        assertThat(m).contains("You'll need Aadhaar, PAN and FSSAI licence to publish.");
    }

    @Test
    void blankNameAndUnknownTypeStillReadWell() {
        String m = VendorInviteService.whatsAppMessage("SOMETHING_NEW", " ", "L", List.of());
        assertThat(m).startsWith("Hi there — start getting bookings on BhramanKaro.")
                .doesNotContain("You'll need");
    }
}
