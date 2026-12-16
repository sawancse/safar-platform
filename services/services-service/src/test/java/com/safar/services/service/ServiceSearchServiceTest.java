package com.safar.services.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.safar.services.entity.ServiceListing;
import com.safar.services.entity.VenueAttributes;
import com.safar.services.repository.ServiceItemRepository;
import com.safar.services.repository.ServiceListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ServiceSearchServiceTest {

    @Mock ServiceListingRepository repo;
    @Mock ServiceItemRepository itemRepo;
    @Mock GeoLocator geo;
    ServiceSearchService svc;
    List<ServiceListing> all = new ArrayList<>();

    @BeforeEach
    void setUp() {
        svc = new ServiceSearchService(repo, itemRepo, geo, new ObjectMapper());
        when(repo.findVerifiedIds(isNull(), isNull())).thenAnswer(i -> all.stream().map(ServiceListing::getId).toList());
        when(repo.findAllById(anyIterable())).thenAnswer(i -> new ArrayList<>(all));
        when(itemRepo.findCheapestActive(anyCollection())).thenReturn(List.of());
        when(geo.forward(anyString())).thenReturn(Optional.empty());
    }

    private ServiceListing add(String name, String type, String city, List<String> pins, boolean outstation,
                               Double lat, Double lng, Integer radius) {
        ServiceListing l = new ServiceListing();
        l.setId(UUID.randomUUID());
        l.setBusinessName(name);
        l.setServiceType(type);
        l.setHomeCity(city);
        l.setServicePincodes(pins);
        l.setOutstationCapable(outstation);
        if (lat != null) { l.setHomeLat(BigDecimal.valueOf(lat)); l.setHomeLng(BigDecimal.valueOf(lng)); }
        l.setDeliveryRadiusKm(radius);
        all.add(l);
        return l;
    }

    private ServiceSearchService.Query q(String type, String text, String where, Double lat, Double lng, boolean onRequest) {
        return new ServiceSearchService.Query(type, null, text, where, null, lat, lng, null, null, false, onRequest, null, null);
    }

    private VenueAttributes venue(String name, String venueType, String locality) {
        VenueAttributes v = new VenueAttributes();
        v.setId(UUID.randomUUID());
        v.setBusinessName(name);
        v.setServiceType("VENUE");
        v.setHomeCity("Hyderabad");
        v.setVenueType(venueType);
        v.setLocality(locality);
        all.add(v);
        return v;
    }

    private List<String> names(ServiceSearchService.Result r) {
        return r.results().stream().map(ServiceSearchService.Card::businessName).toList();
    }

    @Test
    void noLocation_returnsEveryone_withTypeFacets() {
        add("Cake A", "CAKE_DESIGNER", "Bangalore", null, false, null, null, null);
        add("Pandit B", "PANDIT", "Hyderabad", null, false, null, null, null);
        var r = svc.search(q(null, null, null, null, null, true));
        assertThat(r.total()).isEqualTo(2);
        assertThat(r.facets()).containsEntry("CAKE_DESIGNER", 1).containsEntry("PANDIT", 1);
        assertThat(r.location()).isNull();
    }

    @Test
    void cityAlias_matchesAndOutstationRankedAfterLocal() {
        add("Remote", "PANDIT", "Patna", null, true, null, null, null);
        add("Local", "PANDIT", "Bangalore", null, false, null, null, null);
        add("Elsewhere", "PANDIT", "Mumbai", null, false, null, null, null);
        var r = svc.search(q(null, null, "Koramangala, Bengaluru", null, null, true));
        assertThat(names(r)).containsExactly("Local", "Remote");
        assertThat(r.results().get(1).match()).isEqualTo(ServiceSearchService.Match.ON_REQUEST);
        assertThat(names(svc.search(q(null, null, "Bengaluru", null, null, false)))).containsExactly("Local");
    }

    @Test
    void outstationPartnersFartherThan300km_areLeftOut() {
        add("Mysore pandit", "PANDIT", "Mysore", null, true, 12.2958, 76.6394, 25);    // ~140 km
        add("Patna pandit", "PANDIT", "Patna", null, true, 25.5941, 85.1376, 25);      // ~1,600 km
        when(geo.forward("Bangalore")).thenReturn(Optional.of(new GeoLocator.Place(
                "Bangalore", null, "Bangalore", "Karnataka", null, new GeoLocator.Point(12.9716, 77.5946))));
        assertThat(names(svc.search(q(null, null, "Bangalore", null, null, true)))).containsExactly("Mysore pandit");
    }

    @Test
    void typeFilterKeepsFacetsForAllTypes() {
        add("Cake A", "CAKE_DESIGNER", "Bangalore", null, false, null, null, null);
        add("Decor B", "DECORATOR", "Bangalore", null, false, null, null, null);
        var r = svc.search(q("DECORATOR", null, "Bangalore", null, null, true));
        assertThat(names(r)).containsExactly("Decor B");
        assertThat(r.facets()).hasSize(2);
    }

    @Test
    void gps_insideRadius_matchesEvenInAnotherTown_andSortsByDistance() {
        // Customer in Whitefield; vendor based in Hoskote (other "city") 15 km away with a 25 km radius.
        add("Hoskote Tents", "TENT_HOUSE", "Hoskote", null, false, 13.0707, 77.7982, 25);
        add("Far Tents", "TENT_HOUSE", "Mysore", null, false, 12.2958, 76.6394, 25);
        when(geo.reverse(anyDouble(), anyDouble())).thenReturn(Optional.of(new GeoLocator.Place(
                "Whitefield, Bengaluru", "Whitefield", "Bengaluru", "Karnataka", "560066",
                new GeoLocator.Point(12.9698, 77.7500))));
        var r = svc.search(q(null, null, null, 12.9698, 77.7500, true));
        assertThat(names(r)).containsExactly("Hoskote Tents");
        assertThat(r.results().get(0).distanceKm()).isBetween(10.0, 15.0);
        assertThat(r.location().pincode()).isEqualTo("560066");
    }

    @Test
    void pincodeList_isRespected_overRadius() {
        add("Pin vendor", "APPLIANCE_RENTAL", "Bangalore", List.of("560087"), false, 12.95, 77.70, 50);
        assertThat(svc.search(q(null, null, "560087", null, null, true)).total()).isEqualTo(1);
        assertThat(svc.search(q(null, null, "560001", null, null, true)).total()).isZero();
        // City only → shown as PARTIAL ("check your pincode").
        var r = svc.search(q(null, null, "Bangalore", null, null, true));
        assertThat(r.results().get(0).match()).isEqualTo(ServiceSearchService.Match.PARTIAL);
    }

    @Test
    void textSearch_matchesNameTaglineAndType() {
        add("Sweet Layers", "CAKE_DESIGNER", "Bangalore", null, false, null, null, null);
        add("Shubh Puja", "PANDIT", "Bangalore", null, false, null, null, null);
        assertThat(names(svc.search(q(null, "cake", null, null, null, true)))).containsExactly("Sweet Layers");
        assertThat(names(svc.search(q(null, "shubh", null, null, null, true)))).containsExactly("Shubh Puja");
    }

    @Test
    void banquetHallText_becomesVenueSubCategory_evenWhenTheNameDoesNotSayBanquet() {
        venue("Royal Palace", "BANQUET_HALL", "Gachibowli");
        venue("Green Meadows", "LAWN", "Kondapur");
        add("Shubh Puja", "PANDIT", "Hyderabad", null, false, null, null, null);
        var r = svc.search(q(null, "banquet halls", null, null, null, true));
        assertThat(names(r)).containsExactly("Royal Palace");
        assertThat(r.type()).isEqualTo("VENUE");
        assertThat(r.kind()).isEqualTo("BANQUET_HALL");
        assertThat(r.q()).isNull();
        assertThat(r.kinds()).containsEntry("BANQUET_HALL", 1).containsEntry("LAWN", 1);
        assertThat(r.results().get(0).kind()).isEqualTo("BANQUET_HALL");
        // Synonyms, filler words and a locality left in the text.
        assertThat(names(svc.search(q(null, "marriage hall near me", null, null, null, true)))).containsExactly("Royal Palace");
        assertThat(names(svc.search(q(null, "wedding lawn in kondapur", null, null, null, true)))).containsExactly("Green Meadows");
        assertThat(names(svc.search(q(null, "banquet hall kondapur", null, null, null, true)))).isEmpty();
    }

    @Test
    void kindParam_filtersWithinType_andPlainTextStillFindsKindAndLocality() {
        venue("Royal Palace", "BANQUET_HALL", "Gachibowli");
        venue("Green Meadows", "LAWN", "Kondapur");
        var r = svc.search(new ServiceSearchService.Query("VENUE", "LAWN", null, null, null, null, null,
                null, null, false, true, null, null));
        assertThat(names(r)).containsExactly("Green Meadows");
        assertThat(r.kinds()).hasSize(2);
        assertThat(names(svc.search(q(null, "gachibowli", null, null, null, true)))).containsExactly("Royal Palace");
        assertThat(names(svc.search(q(null, "hall", null, null, null, true)))).containsExactly("Royal Palace");
    }

    @Test
    void nameThatLooksLikeAKind_fallsBackToNameSearch() {
        venue("Heritage Banquets", "LAWN", "Kondapur");
        var r = svc.search(q(null, "heritage banquets", null, null, null, true));
        assertThat(names(r)).containsExactly("Heritage Banquets");
        assertThat(r.kind()).isNull();
    }
}
