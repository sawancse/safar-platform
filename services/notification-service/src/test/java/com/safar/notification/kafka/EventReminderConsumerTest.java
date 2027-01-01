package com.safar.notification.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.notification.service.EmailGateway;
import com.safar.notification.service.InAppNotificationService;
import com.safar.notification.service.UserClient;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class EventReminderConsumerTest {

    private final InAppNotificationService inApp = mock(InAppNotificationService.class);
    private final EmailGateway email = mock(EmailGateway.class);
    private final UserClient users = mock(UserClient.class);
    private final EventReminderConsumer consumer = new EventReminderConsumer(inApp, email, users, new ObjectMapper(), "team@example.com");
    private final UUID customer = UUID.randomUUID();
    private final UUID vendor = UUID.randomUUID();

    private void send(String kind) {
        consumer.onReminder("""
                {"kind":"%s","bookingId":"b1","bookingRef":"SF-1","customerId":"%s","partnerId":"%s",
                 "partnerName":"Asha Music","date":"26 Dec","time":"19:00","locality":"Varthur",
                 "deadline":"25 Dec, 8:00 pm","advancePaise":500000,"balancePaise":250000}""".formatted(kind, customer, vendor));
    }

    @Test
    void replyGoesToTheVendor_andPaymentToTheCustomer() {
        send("REPLY_1");
        verify(inApp).create(eq(vendor), any(), contains("Reply by 25 Dec, 8:00 pm"), any(), eq("b1"), any());
        send("ADVANCE_1");
        verify(inApp).create(eq(customer), any(), contains("\u20B95,000"), any(), any(), any());
        send("BALANCE_2");
        verify(inApp).create(eq(customer), any(), contains("\u20B92,500"), any(), any(), any());
        verify(inApp, times(4)).create(any(), any(), any(), any(), any(), any());   // REPLY_1 also tells the customer
    }

    @Test
    void jobTomorrow_goesToBoth() {
        send("TOMORROW");
        verify(inApp).create(eq(customer), any(), contains("Asha Music is coming tomorrow at 19:00"), any(), any(), any());
        verify(inApp).create(eq(vendor), any(), contains("Varthur"), any(), any(), any());
    }

    @Test
    void bothReplyReminders_tellTheTeamToCall() {
        send("REPLY_1");
        verify(email).send(eq("team@example.com"), startsWith("Call Asha Music"), contains("cancelled automatically at 25 Dec, 8:00 pm"));
        send("REPLY_2");
        verify(email).send(eq("team@example.com"), startsWith("Last chance: call Asha Music"), contains("cancelled automatically at 25 Dec, 8:00 pm"));
    }

    @Test
    void customerSeesOtherVendors_onlyWhenNothingIsPaid() {
        String msg = """
                {"kind":"REPLY_1","bookingId":"b1","bookingRef":"SF-1","customerId":"%s","partnerId":"","partnerName":"Asha Music",
                 "date":"26 Dec","deadline":"25 Dec, 8:00 pm","paid":%s%s}""";
        when(users.getUser(customer.toString())).thenReturn(new UserClient.UserInfo("c@example.com", "Ravi", null));
        consumer.onReminder(msg.formatted(customer, false, ",\"others\":[{\"name\":\"Ravi Band\",\"slug\":\"ravi-band\"}]"));
        verify(inApp).create(eq(customer), contains("Still waiting"), contains("ask Ravi Band"), any(), any(), any());
        verify(email).send(eq("c@example.com"), any(), contains("https://bhramankaro.com/services/storefront/ravi-band"));
        consumer.onReminder(msg.formatted(customer, true, ""));
        verify(inApp).create(eq(customer), any(), contains("look for another partner"), any(), any(), any());
        verify(email).send(eq("team@example.com"), contains("paid booking"), contains("find another partner"));
    }

    @Test
    void anOverduePaidBooking_isOnlyForTheTeam() {
        consumer.onReminder("""
                {"kind":"OVERDUE","bookingId":"b1","bookingRef":"SE-1","customerId":"","partnerId":"","date":"30 Apr 2026",
                 "daysOver":1,"onlinePayment":false,"advancePaise":76700,"balancePaise":76700}""");
        verify(email).send(eq("team@example.com"), contains("SE-1"), contains("no online payment ID"));
        verifyNoMoreInteractions(email);
        verifyNoInteractions(inApp);
    }

    @Test
    void aCancelledCashBooking_tellsOnlyTheTeam() {
        consumer.onReminder("""
                {"kind":"CASH_CANCELLED","bookingId":"b1","bookingRef":"SE-1","cashPaise":153400,"byCustomer":true}""");
        verify(email).send(eq("team@example.com"), contains("Cash to settle"), contains("\u20B91,534"));
        verifyNoMoreInteractions(email);
        verifyNoInteractions(inApp);
    }

    @Test
    void aDamageClaim_asksTheCustomer_thenTheTeam_andTellsTheVendorTheResult() {
        String msg = """
                {"kind":"%s","bookingId":"b1","bookingRef":"SE-1","customerId":"%s","partnerId":"%s","partnerName":"Asha Rentals",
                 "depositPaise":600000,"claimPaise":150000,"keptPaise":50000,"disputed":true,"deadline":"8 Jan, 6:00 pm"}""";
        consumer.onReminder(msg.formatted("DAMAGE_CLAIM", customer, ""));
        verify(inApp).create(eq(customer), contains("damage reported"), contains("asks for \u20B91,500 of your \u20B96,000 deposit"), any(), eq("b1"), any());
        consumer.onReminder(msg.formatted("DAMAGE_REVIEW", "", ""));
        verify(email).send(eq("team@example.com"), contains("Decide a damage claim"), contains("The customer disagrees"));
        consumer.onReminder(msg.formatted("DAMAGE_RESULT", "", vendor));
        verify(inApp).create(eq(vendor), any(), contains("\u20B9500 of the deposit is added"), any(), any(), any());
        consumer.onReminder(msg.formatted("DAMAGE_PAY_VENDOR", "", ""));
        verify(email).send(eq("team@example.com"), contains("\u20B91,500 more"), any());
        verifyNoMoreInteractions(inApp);
    }

    @Test
    void aDeclinedJob_tellsOnlyTheTeam() {
        String msg = """
                {"kind":"VENDOR_DECLINED","bookingId":"b1","bookingRef":"SE-1","partnerName":"Asha Rentals","partnerPhone":"9800000001",
                 "date":"2026-12-31","time":"09:00","city":"Mumbai","reason":"Van <b>broke</b>","hadAccepted":%s}""";
        consumer.onReminder(msg.formatted(false));
        verify(email).send(eq("team@example.com"), contains("Find another vendor: Asha Rentals"), contains("Reason: Van &lt;b&gt;broke"));
        consumer.onReminder(msg.formatted(true));
        verify(email).send(eq("team@example.com"), any(), contains("had accepted booking SE-1 but"));
        verifyNoMoreInteractions(email);
        verifyNoInteractions(inApp);
    }

    @Test
    void aRefundableDeposit_isNamedApartFromTheAdvance() {
        String split = "\u20B9565.50 (\u20B9265.50 advance + \u20B9300 refundable deposit)";
        String msg = """
                {"kind":"%s","bookingId":"b1","bookingRef":"SE-1","customerId":"%s","partnerId":"","partnerName":"Asha Rentals",
                 "date":"4 Jan","daysOver":1,"onlinePayment":true,"advancePaise":56550,"depositPaise":30000,"balancePaise":26550}""";
        consumer.onReminder(msg.formatted("ADVANCE_1", customer));
        verify(inApp).create(eq(customer), any(), contains("Pay " + split + " to confirm 4 Jan."), any(), any(), any());
        consumer.onReminder(msg.formatted("OVERDUE", ""));
        verify(email).send(eq("team@example.com"), any(), contains(split + " was paid online. Balance of \u20B9265.50 is not recorded"));
    }

    @Test
    void withoutADeposit_theWordingStays() {
        consumer.onReminder("""
                {"kind":"OVERDUE","bookingId":"b1","bookingRef":"SE-1","customerId":"","partnerId":"","date":"30 Apr 2026",
                 "daysOver":1,"onlinePayment":true,"advancePaise":76700,"depositPaise":0,"balancePaise":0}""");
        verify(email).send(any(), any(), contains("Advance of \u20B9767 was paid online."));
        send("ADVANCE_1");
        verify(inApp).create(eq(customer), any(), contains("Pay \u20B95,000 to confirm 26 Dec."), any(), any(), any());
    }

    @Test
    void anUnreadableMessage_isSkipped() {
        consumer.onReminder("not json");
        verifyNoInteractions(inApp, email);
    }
}
