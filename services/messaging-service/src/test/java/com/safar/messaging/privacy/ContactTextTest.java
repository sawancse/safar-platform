package com.safar.messaging.privacy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ContactTextTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Call me 9876543210", "+919876543210", "+91 98765 43210", "+91-98765-43210", "09876543210",
            "0091 9876543210", "987 654 3210", "9876 543 210", "98-76-54-32-10", "9 8 7 6 5 4 3 2 1 0",
            "9.8.7.6.5.4.3.2.1.0", "(98765) 43210", "98765_43210", "call9876543210now", "98765 \u2013 43210",
            "9876 543211", "budget 7500 and 98765 43211", "९८७६५४३२१०", "मेरा नंबर ९८७६५ ४३२१०",
            "nine eight seven six five four three two one zero",
            "Nine, eight, seven, six, five, four, three, two, one, zero",
            "nau aath saat chhe paanch chaar teen do ek shunya", "नौ आठ सात छह पांच चार तीन दो एक शून्य",
            "nine 8 seven 6 five 4 three 2 one 0", "double nine eight seven six five four three two one",
            "mail asha@example.com", "asha.k+work@mail.co.in", "asha @ example.com", "wa.me/919876543210",
            "https://wa.me/c/919876543210", "https://api.whatsapp.com/send?phone=919876543210", "t.me/ashacook",
            "chat.whatsapp.com/AbCdEf", "98765\u200B43210"})
    void hidesContact(String text) {
        assertThat(ContactText.hasContact(text)).as(text).isTrue();
        assertThat(ContactText.hide(text)).contains(ContactText.HIDDEN).doesNotContain("43210").doesNotContain("asha");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Total is ₹75000", "₹75,000 for 200 guests", "Between 75000-85000", "₹75,000 - 85,000", "₹8,50,000 all in",
            "On 24-12-2026 at 7:30 pm", "2026-12-24 to 2026-12-26", "9-12-2026 for 500 guests", "PIN 560087",
            "7550 560034", "Ref SF-I3LKWP6P", "SAF-BKG-9FBDNW please", "Free on 8, 9, 10, 11, 12, 13",
            "Aadhaar 9876 5432 1012", "2 rooms, 6 adults, 3 kids", "Between 6 and 9 pm", "one or two singers",
            "Room 9, floor 8, block 7", "pay_Nq8Zk2LmA91xYz", "No problem, do the 2 pm slot", "budget 6000-7500 50 guests",
            "Order 1766555555123", "See https://bhramankaro.com/services/live-music", "10:30 to 11:45, 98 guests"})
    void leavesNormalTextAlone(String text) {
        assertThat(ContactText.hide(text)).isEqualTo(text);
    }

    @Test
    void keepsTheRestOfTheMessage() {
        assertThat(ContactText.hide("Hi, 98765 43210 is my number, see you at 7"))
                .isEqualTo("Hi, " + ContactText.HIDDEN + " is my number, see you at 7");
        assertThat(ContactText.hide(null)).isNull();
    }
}
