package com.safar.services.service;

import com.safar.services.entity.VendorInvite;
import com.safar.services.entity.VendorLead;
import com.safar.services.entity.VendorLeadContact.Outcome;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VendorCallListServiceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 25);
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-25T10:00:00+05:30");
    private int n = 0;

    private VendorLead lead(String type) {
        return VendorLead.builder().id(UUID.randomUUID()).phone("+9198765" + String.format("%05d", n++))
                .serviceType(type).city("Hyderabad").status("INVITED").createdAt(NOW.plusSeconds(n)).build();
    }

    private static VendorCallListService.CallList build(List<VendorLead> leads) {
        return VendorCallListService.build(leads, Map.of(), Set.of(), null, null, DAY, Map.of());
    }

    private static void apply(VendorLead l, Outcome o, LocalDate when) {
        VendorCallListService.apply(l, o, null, when, NOW, DAY);
    }

    @Test
    void anInviteThatWasOnlyPreparedIsStillANewVendor() {
        VendorLead l = lead("TENT_HOUSE");
        l.setInvitedAt(NOW.minusDays(11));
        assertThat(build(List.of(l)).fresh()).extracting(i -> i.lead().getId()).containsExactly(l.getId());
    }

    @Test
    void fortyNewVendorsADayCountingThoseAlreadyDone() {
        List<VendorLead> leads = new ArrayList<>();
        for (int i = 0; i < 60; i++) leads.add(lead("MEHENDI"));
        for (int i = 0; i < 15; i++) apply(leads.get(i), Outcome.NO_ANSWER, null);
        var list = build(leads);
        assertThat(list.newToday()).isEqualTo(15);
        assertThat(list.fresh()).hasSize(25);
        assertThat(list.followUps()).isEmpty();      // due tomorrow
    }

    @Test
    void openedLinkFirstThenTheBestRatedWithEnoughRatings() {
        VendorLead plain = lead("VENUE"), few = lead("VENUE"), many = lead("VENUE"), opened = lead("VENUE");
        few.setNotes("Google rating 5.0 (2)");
        many.setNotes("Google rating 4.7 (500)");
        VendorInvite inv = VendorInvite.builder().id(UUID.randomUUID()).openedAt(NOW.minusDays(1)).build();
        opened.setInviteId(inv.getId());
        var list = VendorCallListService.build(List.of(plain, few, many, opened), Map.of(inv.getId(), inv), Set.of(), null, null, DAY, Map.of());
        assertThat(list.fresh()).extracting(i -> i.lead().getId())
                .containsExactly(opened.getId(), many.getId(), few.getId(), plain.getId());
        assertThat(list.fresh().get(0).why()).isEqualTo("OPENED");
    }

    @Test
    void someoneWhoSaidNoIsNeverListedAgainForAnyService() {
        VendorLead makeup = lead("MAKEUP_ARTIST"), mehndi = lead("MEHENDI");
        mehndi.setPhone(makeup.getPhone());
        apply(makeup, Outcome.NOT_INTERESTED, null);
        var list = build(List.of(makeup, mehndi));
        assertThat(list.fresh()).isEmpty();
        assertThat(list.followUps()).isEmpty();
        assertThatThrownBy(() -> apply(makeup, Outcome.MESSAGED, null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void existingVendorsAreLeftOut() {
        VendorLead l = lead("COOK");
        assertThat(VendorCallListService.build(List.of(l), Map.of(), Set.of(l.getPhone().substring(3)), null, null, DAY, Map.of()).fresh()).isEmpty();
    }

    @Test
    void callBackReturnsOnItsDayAndInterestedComesFirst() {
        VendorLead later = lead("VENUE"), due = lead("VENUE"), keen = lead("VENUE");
        apply(later, Outcome.CALL_BACK, DAY.plusDays(5));
        apply(due, Outcome.CALL_BACK, DAY);
        apply(keen, Outcome.INTERESTED, DAY);
        assertThat(build(List.of(later, due, keen)).followUps()).extracting(i -> i.lead().getId())
                .containsExactly(keen.getId(), due.getId());
    }

    @Test
    void weStopAfterThreeTriesWithoutAnAnswer() {
        VendorLead l = lead("VENUE");
        apply(l, Outcome.MESSAGED, null);
        assertThat(l.getFollowUpOn()).isEqualTo(DAY.plusDays(3));
        apply(l, Outcome.NO_ANSWER, null);
        assertThat(l.getFollowUpOn()).isEqualTo(DAY.plusDays(1));
        apply(l, Outcome.NO_ANSWER, null);
        assertThat(l.getFollowUpOn()).isNull();
        var list = build(List.of(l));
        assertThat(list.fresh()).isEmpty();
        assertThat(list.followUps()).isEmpty();
    }

    @Test
    void followUpDateMustBeSensible() {
        VendorLead l = lead("VENUE");
        assertThatThrownBy(() -> apply(l, Outcome.CALL_BACK, DAY.minusDays(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> apply(l, Outcome.CALL_BACK, DAY.plusYears(2))).isInstanceOf(IllegalArgumentException.class);
        assertThat(l.getFirstContactedAt()).isNull();
    }

    @Test
    void statsPerService() {
        VendorLead a = lead("VENUE"), b = lead("VENUE"), c = lead("VENUE"), d = lead("VENUE");
        apply(a, Outcome.INTERESTED, null);
        apply(b, Outcome.NOT_INTERESTED, null);
        apply(c, Outcome.NO_ANSWER, null);
        assertThat(build(List.of(a, b, c, d)).stats())
                .containsExactly(new VendorCallListService.TypeStats("VENUE", 4, 3, 1, 1, 1, 0));
    }

    @Test
    void theCityFilterOffersEveryCityOnTheList() {
        VendorLead a = lead("APPLIANCE_RENTAL"), b = lead("APPLIANCE_RENTAL"), c = lead("VENUE"), none = lead("VENUE");
        a.setCity("Mumbai");
        b.setCity("mumbai ");
        none.setCity(null);
        var list = VendorCallListService.build(List.of(a, b, c, none), Map.of(), Set.of(), null, "Mumbai", DAY, Map.of());
        assertThat(list.cities()).containsExactly("Hyderabad", "Mumbai");      // still all of them while one is chosen
        assertThat(list.fresh()).extracting(i -> i.lead().getId()).containsExactly(a.getId(), b.getId());
    }
}
