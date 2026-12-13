package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.VendorInvite;
import com.safar.services.entity.VendorLead;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.*;

class LeadImportParserTest {

    @Test
    void normalizesIndianMobiles() {
        assertEquals("+919876543210", LeadImportParser.normalizeMobile("98765 43210"));
        assertEquals("+919876543210", LeadImportParser.normalizeMobile("+91-98765-43210"));
        assertEquals("+919876543210", LeadImportParser.normalizeMobile("098765 43210"));
        assertEquals("+919876543210", LeadImportParser.normalizeMobile("919876543210"));
        assertNull(LeadImportParser.normalizeMobile("040 2345 6789"));   // Hyderabad landline
        assertNull(LeadImportParser.normalizeMobile("12345"));
        assertNull(LeadImportParser.normalizeMobile(null));
    }

    @Test
    void freeTextTakesFirstMobileAndUsesRestAsName() {
        var r = LeadImportParser.parse("""
                Sri Balaji Caterers - 98765 43210
                1. Royal Function Hall, Ph: 040-23456789 / +91 91234 56789
                Grand Palace 040 2345 6789
                just a note
                """);
        assertEquals(2, r.rows().size());
        assertEquals("+919876543210", r.rows().get(0).phone());
        assertEquals("Sri Balaji Caterers", r.rows().get(0).businessName());
        assertEquals("+919123456789", r.rows().get(1).phone());
        assertEquals("Royal Function Hall", r.rows().get(1).businessName());
        assertEquals(2, r.rejected().size());
        assertEquals("not an Indian mobile number", r.rejected().get(0).reason());
        assertEquals("no phone number", r.rejected().get(1).reason());
    }

    @Test
    void csvWithHeaderMapsColumns() {
        var r = LeadImportParser.parse("""
                Business Name,Mobile,Category,City,Area
                "Sharma Decor, Events",9988776655,decorator,Hyderabad,Madhapur
                No Phone Co,,VENUE,Pune,
                """);
        assertEquals(1, r.rows().size());
        var row = r.rows().get(0);
        assertEquals("Sharma Decor, Events", row.businessName());
        assertEquals("+919988776655", row.phone());
        assertEquals("decorator", row.serviceType());
        assertEquals("Hyderabad", row.city());
        assertEquals("Madhapur", row.locality());
        assertEquals(3, r.rejected().get(0).line());
    }

    @Test
    void tooManyLinesIsRefused() {
        String text = "9876543210\n".repeat(LeadImportParser.MAX_LINES + 5);
        assertThrows(IllegalArgumentException.class, () -> LeadImportParser.parse(text));
    }

    @Test
    void serviceTypeIsMatchedLoosely() {
        assertEquals("STAFF_HIRE", VendorLeadService.serviceTypeOrNull("staff hire"));
        assertEquals("VENUE", VendorLeadService.serviceTypeOrNull(" venue "));
        assertNull(VendorLeadService.serviceTypeOrNull("plumber"));
    }

    @Test
    void whatsAppLinkUsesDigitsAndEncodesSpaces() {
        assertEquals("https://wa.me/919876543210?text=Hi%20there%0Ahttps%3A%2F%2Fx",
                VendorLeadService.whatsAppUrl("+919876543210", "Hi there\nhttps://x"));
    }

    @Test
    void leadStageFollowsTheInvite() {
        VendorLead lead = VendorLead.builder().status("INVITED").phone("+919876543210").serviceType("VENUE").build();
        VendorInvite inv = new VendorInvite();
        assertEquals("INVITED", VendorLeadService.view(lead, inv).stage());
        inv.setOpenedAt(OffsetDateTime.now());
        assertEquals("OPENED", VendorLeadService.view(lead, inv).stage());
        inv.setSubmittedAt(OffsetDateTime.now());
        assertEquals("SUBMITTED", VendorLeadService.view(lead, inv).stage());
        inv.setCompletedAt(OffsetDateTime.now());
        assertEquals("ONBOARDED", VendorLeadService.view(lead, inv).stage());
        lead.setStatus("NOT_INTERESTED");
        assertEquals("NOT_INTERESTED", VendorLeadService.view(lead, inv).stage());
    }

    @Test
    void parsesGooglePlacesResponse() throws Exception {
        var json = new ObjectMapper().readTree("""
                {"places":[
                  {"id":"abc","displayName":{"text":"Sri Krishna Banquet"},"formattedAddress":"Gachibowli, Hyderabad",
                   "internationalPhoneNumber":"+91 98480 12345","rating":4.3,"userRatingCount":210,
                   "googleMapsUri":"https://maps.google.com/?cid=1"},
                  {"id":"def","displayName":{"text":"Old Hall"},"nationalPhoneNumber":"040 2345 6789"},
                  {"id":"ghi","displayName":{"text":"No Phone"}}
                ],"nextPageToken":"tok"}""");
        var page = GooglePlacesClient.parse(json);
        assertEquals("tok", page.nextPageToken());
        assertEquals(3, page.places().size());
        assertEquals("+919848012345", page.places().get(0).phone());
        assertEquals(4.3, page.places().get(0).rating());
        assertNull(page.places().get(1).phone());
        assertEquals("040 2345 6789", page.places().get(1).rawPhone());
        assertNull(page.places().get(2).rawPhone());
    }
}
