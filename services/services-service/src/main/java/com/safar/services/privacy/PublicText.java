package com.safar.services.privacy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Objects;

/** Public listing text can't carry a phone number, email or WhatsApp link. */
public final class PublicText {

    private static final ObjectMapper JSON = new ObjectMapper();

    private PublicText() {}

    /** Fields of a listing nobody but the vendor and admins can see, or that hold no text. */
    private static final java.util.Set<String> NOT_PUBLIC = java.util.Set.of("vendorUserId", "homeAddress",
            "homePincode", "homeLat", "homeLng", "servicePincodes", "heroImageUrl", "rateCard");
    private static final java.util.Map<String, String> LABELS = java.util.Map.of("businessName", "business name",
            "tagline", "tagline", "aboutMd", "about text", "vendorSlug", "page link",
            "cancellationTermsMd", "cancellation terms");

    /** Every public field in a listing edit. Values equal to what the listing already has are not checked. */
    public static void checkListing(java.util.Map<String, Object> edit, Object listing) {
        var bean = listing == null ? null
                : org.springframework.beans.PropertyAccessorFactory.forBeanPropertyAccess(listing);
        edit.forEach((field, value) -> {
            if (NOT_PUBLIC.contains(field) || value == null) return;
            Object now = bean != null && bean.isReadableProperty(field) ? bean.getPropertyValue(field) : null;
            String current = now == null ? null : now instanceof String s && isJson(s) ? s : JSON.valueToTree(now).toString();
            checkJson(LABELS.getOrDefault(field, "listing details"), value, current);
        });
    }

    private static boolean isJson(String s) {
        return s.startsWith("{") || s.startsWith("[");
    }

    /** Checks text being saved. Text that isn't changing is left alone, so old listings can still be edited. */
    public static void check(String field, String text, String current) {
        if (!Objects.equals(text, current) && ContactText.hasContact(text)) throw refuse(field);
    }

    /** Same for structured data, where only the text values are checked. */
    public static void checkJson(String field, Object value, String current) {
        if (value == null) return;
        JsonNode node = JSON.valueToTree(value);
        JsonNode old = null;
        try {
            if (current != null) old = JSON.readTree(current);
        } catch (Exception ignored) { /* unreadable old value: check the new one */ }
        if (!node.equals(old) && !ContactAccess.hideInJson(node.toString()).equals(node.toString())) throw refuse(field);
    }

    private static IllegalArgumentException refuse(String field) {
        return new IllegalArgumentException("Please remove the phone number, email or WhatsApp link from the " + field
                + ". Customers message you on BhramanKaro, and get your number once they have paid.");
    }
}
