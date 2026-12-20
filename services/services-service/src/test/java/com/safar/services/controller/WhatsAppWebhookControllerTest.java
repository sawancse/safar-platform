package com.safar.services.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.service.WhatsAppConsentService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WhatsAppWebhookControllerTest {

    private static final String URL = "/api/v1/services/whatsapp/webhook";
    private final WhatsAppConsentService consents = mock(WhatsAppConsentService.class);

    private MockMvc mvc(String token, String secret) {
        return MockMvcBuilders.standaloneSetup(
                new WhatsAppWebhookController(consents, new ObjectMapper(), token, secret)).build();
    }

    private int post(String value) throws Exception {
        String body = "{\"entry\":[{\"changes\":[{\"value\":" + value + "}]}]}";
        return mvc("tok", "secret").perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(URL)
                .contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8))
                .header("X-Hub-Signature-256", sign(body))).andReturn().getResponse().getStatus();
    }

    private static String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("secret".getBytes(), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void answersTheChallengeOnlyWithTheRightToken() throws Exception {
        mvc("tok", "secret").perform(get(URL).param("hub.mode", "subscribe").param("hub.verify_token", "tok")
                .param("hub.challenge", "123")).andExpect(status().isOk()).andExpect(content().string("123"));
        mvc("tok", "secret").perform(get(URL).param("hub.mode", "subscribe").param("hub.verify_token", "bad")
                .param("hub.challenge", "123")).andExpect(status().isForbidden());
        mvc("", "").perform(get(URL).param("hub.mode", "subscribe").param("hub.verify_token", "")
                .param("hub.challenge", "123")).andExpect(status().isForbidden());
    }

    @Test
    void refusesUnsignedWronglySignedOrUnconfigured() throws Exception {
        String body = "{}";
        var json = MediaType.APPLICATION_JSON;
        mvc("tok", "secret").perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(URL)
                .contentType(json).content(body)).andExpect(status().isUnauthorized());
        mvc("tok", "secret").perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(URL)
                .contentType(json).content("{ }").header("X-Hub-Signature-256", sign(body))).andExpect(status().isUnauthorized());
        mvc("tok", "").perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(URL)
                .contentType(json).content(body).header("X-Hub-Signature-256", sign(body))).andExpect(status().isUnauthorized());
        verifyNoInteractions(consents);
    }

    @Test
    void recordsStopFromTextButtonAndWhatsAppSetting() throws Exception {
        assertThat(post("{\"messages\":[{\"from\":\"919876543210\",\"type\":\"text\",\"text\":{\"body\":\"Stop.\"}},"
                + "{\"from\":\"919876543211\",\"type\":\"button\",\"button\":{\"text\":\"Stop promotions\"}},"
                + "{\"from\":\"919876543212\",\"type\":\"text\",\"text\":{\"body\":\"Yes\"}}]}")).isEqualTo(200);
        assertThat(post("{\"user_preferences\":[{\"wa_id\":\"919876543213\",\"value\":\"stop\"},"
                + "{\"wa_id\":\"919876543214\",\"value\":\"resume\"}]}")).isEqualTo(200);
        verify(consents).optOut("919876543210", "whatsapp-reply");
        verify(consents).optOut("919876543211", "whatsapp-reply");
        verify(consents).optOut("919876543213", "whatsapp-reply");
        verifyNoMoreInteractions(consents);
    }

    @Test
    void oneUnusableNumberDoesNotBlockTheNext() throws Exception {
        doThrow(new IllegalArgumentException("x")).when(consents).optOut(eq("14155550100"), any());
        assertThat(post("{\"messages\":[{\"from\":\"14155550100\",\"type\":\"text\",\"text\":{\"body\":\"stop\"}},"
                + "{\"from\":\"919876543210\",\"type\":\"text\",\"text\":{\"body\":\"stop\"}}]}")).isEqualTo(200);
        verify(consents).optOut("919876543210", "whatsapp-reply");
    }

    @Test
    void databaseErrorIsNotSwallowed() {
        doThrow(new RuntimeException("db down")).when(consents).optOut(any(), any());
        assertThatThrownBy(() -> post("{\"messages\":[{\"from\":\"919876543210\",\"type\":\"text\",\"text\":{\"body\":\"stop\"}}]}"))
                .hasRootCauseMessage("db down");
    }

    @ParameterizedTest
    @ValueSource(strings = {"STOP", "stop!!", "Please stop", "Unsubscribe", "Don't message me", "opt-out", "band karo", "बंद करो"})
    void stopWords(String s) {
        assertThat(WhatsAppWebhookController.isStop(s)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Yes", "Hi", "How do I list my PG?", "non-stop music"})
    void otherWords(String s) {
        assertThat(WhatsAppWebhookController.isStop(s)).isFalse();
    }
}
