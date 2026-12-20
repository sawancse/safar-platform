package com.safar.services.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.service.WhatsAppConsentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Meta WhatsApp Cloud API webhook: records a STOP reply as an opt-out, and logs messages that failed.
 * Refuses everything until WHATSAPP_VERIFY_TOKEN and WHATSAPP_APP_SECRET are set.
 * Replying YES is not an opt-in here: consent needs the wording on the /whatsapp form.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/services/whatsapp/webhook")
public class WhatsAppWebhookController {

    /** A message that starts like this is a stop request. A wrong match only means we stay silent. */
    private static final Pattern STOP = Pattern.compile(
            "^(please |pls |plz )?(stop|unsubscribe|opt ?out|remove me|do not (message|contact)|don ?t (message|contact)"
                    + "|band kar|mat bhejo|बंद|रोक)");

    private final WhatsAppConsentService consents;
    private final ObjectMapper json;
    private final String verifyToken;
    private final String appSecret;

    public WhatsAppWebhookController(WhatsAppConsentService consents, ObjectMapper json,
                                     @Value("${whatsapp.verify-token:}") String verifyToken,
                                     @Value("${whatsapp.app-secret:}") String appSecret) {
        this.consents = consents;
        this.json = json;
        this.verifyToken = verifyToken;
        this.appSecret = appSecret;
    }

    /** Meta calls this once when the webhook is saved in the app dashboard. */
    @GetMapping(produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> verify(@RequestParam(name = "hub.mode", required = false) String mode,
                                         @RequestParam(name = "hub.verify_token", required = false) String token,
                                         @RequestParam(name = "hub.challenge", required = false) String challenge) {
        boolean ok = !verifyToken.isBlank() && "subscribe".equals(mode) && token != null && challenge != null
                && same(verifyToken, token);
        return ok ? ResponseEntity.ok(challenge) : ResponseEntity.status(403).build();
    }

    /** A database error is left to surface as a 5xx, so Meta sends the STOP again. */
    @PostMapping
    public ResponseEntity<Void> receive(@RequestHeader(name = "X-Hub-Signature-256", required = false) String signature,
                                        @RequestBody byte[] body) {
        if (!signed(signature, body)) return ResponseEntity.status(401).build();
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (IOException e) {
            return ResponseEntity.badRequest().build();
        }
        for (JsonNode entry : root.path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                JsonNode value = change.path("value");
                for (JsonNode m : value.path("messages")) {
                    if (isStop(text(m))) stop(m.path("from").asText(""));
                }
                // WhatsApp's own "stop marketing messages" control
                for (JsonNode p : value.path("user_preferences")) {
                    if ("stop".equalsIgnoreCase(p.path("value").asText())) stop(p.path("wa_id").asText(""));
                }
                for (JsonNode s : value.path("statuses")) {
                    if ("failed".equals(s.path("status").asText())) {
                        JsonNode err = s.path("errors").path(0);
                        log.warn("WhatsApp message {} failed: {} {}", s.path("id").asText(),
                                err.path("code").asText(), err.path("title").asText());
                    }
                }
            }
        }
        return ResponseEntity.ok().build();
    }

    private void stop(String from) {
        try {
            consents.optOut(from, "whatsapp-reply");
        } catch (IllegalArgumentException e) {
            // Not an Indian mobile, or no number was shared. Sending it again would not help.
            log.warn("WhatsApp STOP without a usable Indian mobile number; record it by hand");
        }
    }

    private static String text(JsonNode m) {
        return switch (m.path("type").asText()) {
            case "text" -> m.path("text").path("body").asText();
            case "button" -> m.path("button").path("text").asText();
            case "interactive" -> m.path("interactive").path("button_reply").path("title").asText();
            default -> "";
        };
    }

    static boolean isStop(String text) {
        String t = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
        return STOP.matcher(t).find();
    }

    private boolean signed(String header, byte[] body) {
        if (appSecret.isBlank() || header == null) return false;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(appSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return same("sha256=" + HexFormat.of().formatHex(mac.doFinal(body)), header);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
