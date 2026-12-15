package com.safar.notification.kafka;

import com.safar.notification.dto.EmailContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** V44 carpentry / interiors: site-visit notice text and service labels. */
class SiteVisitNotificationTest {

    @Test
    void visitBodySaysWhenAndThatNothingIsDueYet() {
        String body = EventBookingConsumer.visitBody("Sharma Woodworks", "SF-AB12CD", "2026-12-17", "11:00", "Will call first");
        assertTrue(body.contains("on 2026-12-17 at 11:00"));
        assertTrue(body.contains("SF-AB12CD"));
        assertTrue(body.contains("Nothing to pay until you accept it"));
        assertTrue(body.endsWith("Note: Will call first"));
        assertEquals("Sharma Woodworks will visit to measure", EventBookingConsumer.visitTitle("Sharma Woodworks"));
    }

    @Test
    void visitBodyWithoutDateOrNote() {
        String body = EventBookingConsumer.visitBody("Sharma Woodworks", "SF-AB12CD", "", "", "");
        assertTrue(body.contains("will visit soon"));
        assertFalse(body.contains("Note:"));
    }

    @Test
    void labelsForNewTypes() {
        EmailContext c = new EmailContext();
        c.setServiceCategory("CARPENTER");
        assertEquals("carpentry", c.getServiceLabel());
        assertEquals("carpenter", c.getServiceProviderNoun());
        c.setServiceCategory("INTERIOR_DESIGNER");
        assertEquals("interiors", c.getServiceLabel());
        assertEquals("interior designer", c.getServiceProviderNoun());
    }
}
