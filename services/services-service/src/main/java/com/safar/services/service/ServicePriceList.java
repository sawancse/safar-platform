package com.safar.services.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-side prices for the fixed-price order pages (cake, decor, appliances, pandit, live music,
 * staff). The browser only says WHAT was picked; the total, and the names the partner sees, come
 * from here. These are the standard prices; an admin can replace each one (FixedPriceService), and
 * the website and mobile app load the replacements. Keep the standard ones in sync with safar-web
 * app/services/&lt;service&gt;/catalog.ts and the mobile app's panditCatalog.ts: a booking whose
 * displayed total differs is refused before anything is paid.
 */
public final class ServicePriceList {

    private ServicePriceList() {}

    record Item(String label, long paise) {}

    /** Server price + menuDescription with its breakdown and names replaced by the server's. */
    public record Priced(String type, long total, long advance, String menuDescription,
                         Integer hours, String staffRolesJson, long deposit) {}

    static final int GST_PCT = 18;
    static final long SOUND_EQUIPMENT_PAISE = 200_000;
    static final long APPLIANCE_DELIVERY_PAISE = 30_000;
    static final int STAFF_SHIFT_HOURS = 4;

    static final Map<String, Item> CAKE_WEIGHTS = Map.ofEntries(
            item("0.5", "0.5 KG", 100_000),
            item("1", "1 KG", 180_000),
            item("1.5", "1.5 KG", 250_000),
            item("2", "2 KG", 320_000),
            item("3", "3 KG", 450_000),
            item("5", "5 KG", 700_000));

    /** paise = extra for the design */
    static final Map<String, Item> CAKES = Map.ofEntries(
            item("anniv_two_tier_gold", "Two-tier Gold", 50_000),
            item("anniv_rose_garden", "Rose Garden", 150_000),
            item("anniv_classic_heart", "Classic Heart", 0),
            item("anniv_floral_vintage", "Floral Vintage", 50_000),
            item("anniv_silver", "Silver Jubilee", 150_000),
            item("anniv_golden", "Golden Jubilee", 150_000),
            item("birthday_chocolate", "Chocolate Drip", 0),
            item("birthday_photo_print", "Photo-print Cake", 50_000),
            item("birthday_number", "Number / Letter shape", 50_000),
            item("birthday_classic", "Classic Vanilla", 0),
            item("birthday_premium", "Premium Buttercream", 50_000),
            item("birthday_rainbow", "Rainbow", 50_000),
            item("kids_unicorn", "Unicorn", 50_000),
            item("kids_superhero", "Superhero", 50_000),
            item("kids_princess", "Princess", 50_000),
            item("kids_cartoon", "Cartoon Character", 50_000),
            item("baby_girl_pink", "Baby Girl Pink", 50_000),
            item("baby_boy_blue", "Baby Boy Blue", 50_000),
            item("baby_pastel", "Pastel Neutral", 50_000),
            item("wedding_three_tier", "Three-tier Classic", 150_000),
            item("wedding_mini", "Mini Wedding Tower", 50_000),
            item("wedding_floral", "Floral Cascade", 150_000),
            item("wedding_fondant", "Fondant Designer", 150_000),
            item("other_bachelor", "Bachelor Party", 50_000),
            item("other_farewell", "Office Farewell", 0),
            item("other_promotion", "Promotion", 0),
            item("other_floral", "Floral Buttercream", 50_000));

    static final Map<String, Item> DECORATIONS = Map.ofEntries(
            item("anniv_love_you_room", "Love You Room Decoration", 300_000),
            item("anniv_rose_gold", "Rose Gold Anniversary Decoration", 432_800),
            item("anniv_first_night_rose", "First Night With Rose Decoration", 500_000),
            item("anniv_first_night_dim", "First Night With Dim Light Decor", 650_000),
            item("anniv_stage", "Anniversary Stage Decor", 850_000),
            item("birthday_balloon_arch", "Classic Balloon Arch", 250_000),
            item("birthday_kids_theme", "Kids Themed Decor", 400_000),
            item("birthday_number_ballooons", "Number Balloon Stage", 450_000),
            item("baby_pink_theme", "Baby Girl Pink Theme", 500_000),
            item("baby_blue_theme", "Baby Boy Blue Theme", 500_000),
            item("wedding_mandap", "Floral Mandap", 2_500_000),
            item("wedding_reception", "Reception Stage", 2_000_000),
            item("housewarming_floral", "Floral Entrance", 300_000),
            item("pooja_silk_altar", "Silk Flower Altar", 350_000),
            item("other_corporate", "Corporate Stage", 600_000));

    /** per piece per day */
    static final Map<String, Item> APPLIANCES = Map.ofEntries(
            item("gas_stove_2b", "2-Burner Gas Stove", 40_000),
            item("gas_stove_4b", "4-Burner Commercial Stove", 100_000),
            item("induction", "Induction Cooktop", 30_000),
            item("tandoor", "Portable Tandoor", 180_000),
            item("electric_grill", "Electric Grill / BBQ", 60_000),
            item("chafing_full", "Full-Size Chafing Dish", 25_000),
            item("chafing_half", "Half-Size Chafing Dish", 15_000),
            item("soup_warmer", "Soup / Curry Warmer", 20_000),
            item("mixer_grinder", "Heavy-Duty Mixer Grinder", 30_000),
            item("wet_grinder", "Wet Grinder (Idli/Dosa)", 50_000),
            item("food_processor", "Commercial Food Processor", 70_000),
            item("coffee_urn", "Coffee Urn (10L)", 30_000),
            item("tea_urn", "Tea / Chai Urn (15L)", 35_000),
            item("juice_dispenser", "Juice Dispenser (3 × 7L)", 50_000),
            item("dispenser_6l", "Beverage Dispenser (6L)", 20_000),
            item("kadai_induction_large", "Large Induction-Safe Kadai", 25_000),
            item("knives_chopping_set", "Chopping Boards + Knife Set", 15_000));

    static final Map<String, Item> PUJAS = Map.ofEntries(
            item("griha_pravesh_standard", "Griha Pravesh (Standard)", 350_000),
            item("griha_pravesh_premium", "Griha Pravesh (Premium)", 600_000),
            item("vastu_shanti", "Vastu Shanti Puja", 900_000),
            item("satyanarayan_small", "Satyanarayan Puja (Small)", 300_000),
            item("silver_jubilee", "Silver Jubilee Puja", 750_000),
            item("golden_jubilee", "Golden Jubilee Puja", 1_200_000),
            item("ayush_homam", "Ayush Homam (Birthday)", 600_000),
            item("navagraha_shanti", "Navagraha Shanti Puja", 1_000_000),
            item("car_puja", "Vehicle / Car Puja", 150_000),
            item("namkaran", "Namkaran (Naming)", 500_000),
            item("annaprashan", "Annaprashan (First Rice)", 500_000),
            item("lakshmi_puja_diwali", "Lakshmi Puja (Diwali)", 500_000),
            item("ganesh_puja", "Ganesh Chaturthi Puja", 400_000),
            item("engagement", "Engagement (Sagai) Puja", 800_000),
            item("wedding_pandit", "Wedding Pandit (Full)", 2_500_000),
            item("bhoomi_pujan", "Bhoomi Pujan (Ground-breaking)", 550_000),
            item("kaal_sarp_dosh", "Kaal Sarp Dosh Nivaran", 1_100_000),
            item("mangal_dosh_shanti", "Mangal Dosh (Manglik) Shanti", 700_000),
            item("pitra_dosh_shanti", "Pitra Dosh / Shradh Shanti", 650_000),
            item("shani_shanti", "Shani Shanti / Sade Sati Puja", 700_000),
            item("sundarkand_paath", "Sundarkand Paath", 350_000),
            item("maha_mrityunjaya_jaap", "Maha Mrityunjaya Jaap", 1_100_000),
            item("rudrabhishek", "Rudrabhishek Puja", 650_000),
            item("mundan", "Mundan (Tonsure) Ceremony", 400_000),
            item("custom_puja", "Custom / Any other puja", 300_000));

    static final Map<String, Item> GENRES = Map.ofEntries(
            item("BOLLYWOOD", "Bollywood", 900_000),
            item("CLASSICAL", "Classical (Hindustani/Carnatic)", 1_200_000),
            item("WESTERN", "Western", 1_100_000),
            item("SUFI", "Sufi", 1_100_000),
            item("GHAZAL", "Ghazal", 1_000_000),
            item("ROCK", "Rock / Band", 1_500_000),
            item("JAZZ", "Jazz", 1_300_000),
            item("INDIAN_FOLK", "Indian Folk", 900_000),
            item("KIRTAN_BHAJAN", "Kirtan / Bhajan", 800_000),
            item("TAMIL_TELUGU", "Tamil / Telugu", 1_000_000));

    /** per person for the first 4 hours */
    static final Map<String, Item> STAFF = Map.ofEntries(
            item("waiter", "Waiter", 99_900),
            item("bartender", "Bartender", 256_900),
            item("cleaner", "Cleaner", 99_900));

    static final Map<String, Long> STAFF_EXTRA_HOUR = Map.of("waiter", 20_000L, "bartender", 50_000L, "cleaner", 20_000L);

    private static final ObjectMapper JSON = new ObjectMapper();

    private static Map.Entry<String, Item> item(String key, String label, long paise) {
        return Map.entry(key, new Item(label, paise));
    }

    /** Prices an admin set: kind → item key → amount. Empty = everything at the standard price. */
    public record Overrides(Map<String, Map<String, Long>> byKind) {
        static final Overrides NONE = new Overrides(Map.of());

        long of(String kind, String key, long standard) {
            return byKind.getOrDefault(kind, Map.of()).getOrDefault(key, standard);
        }

        /** The extra for the customer's date; when it is a weekend and a muhurat day, only the higher one. */
        DatePrice datePrice(String type, LocalDate date) {
            long weekend = of(WEEKEND, type, 0);
            long muhurat = of(MUHURAT, type, 0);
            if (weekend == 0 && muhurat == 0) return DatePrice.NONE;
            if (date == null) throw new IllegalArgumentException("Choose the date");
            if (date.getDayOfWeek().getValue() < 6) weekend = 0;
            if (of(MUHURAT_DATE, date.toString(), 0) == 0) muhurat = 0;
            if (weekend == 0 && muhurat == 0) return DatePrice.NONE;
            return muhurat >= weekend ? new DatePrice(muhurat, "Muhurat day") : new DatePrice(weekend, "Weekend");
        }
    }

    /** Extra in 1/100 percent (1000 = 10%) for a date, and why. */
    record DatePrice(long rate, String reason) {
        static final DatePrice NONE = new DatePrice(0, null);

        /** In whole rupees; the website and mobile app round the same way. */
        long on(long paise) {
            return Math.round(paise * rate / 1_000_000.0) * 100;
        }
    }

    /** Extra per service type for Saturdays and Sundays, and for the muhurat days an admin listed. */
    public static final String WEEKEND = "WEEKEND_PCT";
    public static final String MUHURAT = "MUHURAT_PCT";
    /** key = the date (2027-02-14), amount = 1 */
    public static final String MUHURAT_DATE = "MUHURAT_DATE";

    /** Refundable deposit per piece, for the whole rental. ₹0 until an admin sets it. */
    public static final String APPLIANCE_DEPOSIT = "APPLIANCE_DEPOSIT";

    /** Commission is in 1/100 percent (1500 = 15%), everything else in paise. */
    public static final String COMMISSION = "COMMISSION";
    static final long STANDARD_COMMISSION = 1_500;

    /** One thing an admin can price. */
    public record Entry(String kind, String key, String label, long standard) {}

    /** Everything an admin can price, by kind and then by name. */
    static List<Entry> entries() {
        List<Entry> all = new java.util.ArrayList<>();
        add(all, "PUJA", PUJAS);
        add(all, "CAKE_WEIGHT", CAKE_WEIGHTS);
        add(all, "CAKE_DESIGN", CAKES);
        add(all, "DECOR", DECORATIONS);
        add(all, "GENRE", GENRES);
        add(all, "STAFF", STAFF);
        STAFF.forEach((k, i) -> all.add(new Entry("STAFF_EXTRA_HOUR", k, i.label() + ", extra hour", STAFF_EXTRA_HOUR.get(k))));
        add(all, "APPLIANCE", APPLIANCES);
        APPLIANCES.forEach((k, i) -> all.add(new Entry(APPLIANCE_DEPOSIT, k, i.label(), 0)));
        all.add(new Entry("FEE", "sound_equipment", "Live music: sound equipment", SOUND_EQUIPMENT_PAISE));
        all.add(new Entry("FEE", "appliance_delivery", "Appliances: delivery and pickup", APPLIANCE_DELIVERY_PAISE));
        Map.of("PANDIT_PUJA", "Puja", "DESIGNER_CAKE", "Cakes", "EVENT_DECOR", "Decoration", "LIVE_MUSIC", "Live music",
                "STAFF_HIRE", "Event staff", "APPLIANCE_RENTAL", "Appliances", "DRIVER_HIRE", "Driver hire (general page)",
                "COOK_EVENT", "Cook for an event", "COOK_BOOKING", "Cook at home")
                .forEach((k, label) -> all.add(new Entry(COMMISSION, k, label, STANDARD_COMMISSION)));
        Map.of("PANDIT_PUJA", "Puja", "DESIGNER_CAKE", "Cakes", "EVENT_DECOR", "Decoration", "LIVE_MUSIC", "Live music",
                "STAFF_HIRE", "Event staff", "APPLIANCE_RENTAL", "Appliances (not on delivery)").forEach((k, label) -> {
            all.add(new Entry(WEEKEND, k, label, 0));
            all.add(new Entry(MUHURAT, k, label, 0));
        });
        all.sort(java.util.Comparator.comparing(Entry::kind).thenComparing(Entry::label));
        return all;
    }

    private static void add(List<Entry> all, String kind, Map<String, Item> items) {
        items.forEach((k, i) -> all.add(new Entry(kind, k, i.label(), i.paise())));
    }

    public static boolean handles(String type) {
        return type != null && switch (type) {
            case "DESIGNER_CAKE", "EVENT_DECOR", "APPLIANCE_RENTAL", "PANDIT_PUJA", "LIVE_MUSIC", "STAFF_HIRE" -> true;
            default -> false;
        };
    }

    /** @throws IllegalArgumentException when the choice is unknown or the customer was shown another total */
    public static Priced price(String menuDescription, LocalDate date, Overrides prices) {
        Map<String, Object> md;
        try {
            md = JSON.readValue(menuDescription, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid booking details");
        }
        String type = String.valueOf(md.get("type"));
        Map<?, ?> shown = md.get("breakdown") instanceof Map<?, ?> m ? m : Map.of();
        Map<String, Object> b = new LinkedHashMap<>();
        long service;
        long flat = 0;   // part of the service price that is the same on every date
        long coupon = 5_000;
        int advancePct = 60;
        Integer hours = null;
        String staffRoles = null;
        long deposit = 0;   // refundable, on top of the total
        switch (type) {
            case "DESIGNER_CAKE" -> {
                Item weight = pick(prices, "CAKE_WEIGHT", CAKE_WEIGHTS, md, "weightKey", "weight", "Choose the cake weight");
                Item cake = pick(prices, "CAKE_DESIGN", CAKES, md, "cakeKey", "cakeLabel", "Choose a cake");
                long eggless = Boolean.TRUE.equals(md.get("eggless")) ? weight.paise() / 10 : 0;
                b.put("weightBase", weight.paise());
                b.put("tierAdd", cake.paise());
                b.put("egglessAdd", eggless);
                service = weight.paise() + cake.paise() + eggless;
                advancePct = 100;   // cakes are paid in full when ordering
            }
            case "EVENT_DECOR" -> service = pick(prices, "DECOR", DECORATIONS, md, "decorKey", "decorLabel", "Choose a decoration").paise();
            case "PANDIT_PUJA" -> service = pick(prices, "PUJA", PUJAS, md, "pujaKey", "pujaLabel", "Choose a puja").paise();
            case "LIVE_MUSIC" -> {
                Item genre = pick(prices, "GENRE", GENRES, md, "genre", "genreLabel", "Choose a genre");
                Object preference = md.get("preference");
                if (!"WITH_SOUND".equals(preference) && !"WITHOUT_SOUND".equals(preference)) {
                    throw new IllegalArgumentException("Choose with or without sound equipment");
                }
                long equipment = "WITH_SOUND".equals(preference) ? prices.of("FEE", "sound_equipment", SOUND_EQUIPMENT_PAISE) : 0;
                md.put("withSoundEquipment", equipment > 0);
                b.put("base", genre.paise());
                b.put("equipment", equipment);
                service = genre.paise() + equipment;
            }
            case "STAFF_HIRE" -> {
                Item role = pick(prices, "STAFF", STAFF, md, "role", "roleLabel", "Choose the staff you need");
                int count = whole(md.get("count"), 1, 100, "Staff must be between 1 and 100");
                hours = whole(md.get("hours"), 2, 12, "Hours must be between 2 and 12");
                String roleKey = (String) md.get("role");
                long extraHour = prices.of("STAFF_EXTRA_HOUR", roleKey, STAFF_EXTRA_HOUR.get(roleKey));
                long perPerson = role.paise() + Math.max(0, hours - STAFF_SHIFT_HOURS) * extraHour;
                b.put("perPerson", perPerson);
                b.put("count", count);
                b.put("hours", hours);
                service = perPerson * count;
                staffRoles = "{\"" + md.get("role") + "\":" + count + "}";
            }
            case "APPLIANCE_RENTAL" -> {
                int days = rentalDays(md);
                md.put("rentalDays", days);
                long subtotal = 0;
                if (!(md.get("items") instanceof List<?> items) || items.isEmpty() || items.size() > 100) {
                    throw new IllegalArgumentException("Choose at least one appliance");
                }
                List<Map<String, Object>> priced = new java.util.ArrayList<>();
                List<Map<String, Object>> deposits = new java.util.ArrayList<>();
                for (Object o : items) {
                    Object key = o instanceof Map<?, ?> m ? m.get("key") : null;
                    Item a = key instanceof String k ? APPLIANCES.get(k) : null;
                    if (a == null) throw new IllegalArgumentException("An appliance in your cart isn't available anymore");
                    long daily = prices.of("APPLIANCE", (String) key, a.paise());
                    int qty = whole(((Map<?, ?>) o).get("qty"), 1, 500, "Quantity must be between 1 and 500");
                    subtotal += daily * qty * days;
                    Map<String, Object> line = new LinkedHashMap<>();
                    line.put("key", key);
                    line.put("label", a.label());
                    line.put("qty", qty);
                    line.put("dailyRatePaise", daily);
                    priced.add(line);
                    long each = prices.of(APPLIANCE_DEPOSIT, (String) key, 0);
                    if (each > 0) {
                        deposit += each * qty;
                        Map<String, Object> d = new LinkedHashMap<>();
                        d.put("label", a.label());
                        d.put("qty", qty);
                        d.put("unitPaise", each);
                        d.put("linePaise", each * qty);
                        deposits.add(d);
                    }
                }
                md.put("items", priced);
                md.remove("deposit");
                if (deposit > 0) md.put("deposit", Map.of("totalPaise", deposit, "lines", deposits));
                b.put("subtotal", subtotal);
                long delivery = prices.of("FEE", "appliance_delivery", APPLIANCE_DELIVERY_PAISE);
                b.put("delivery", delivery);
                service = subtotal + delivery;
                flat = delivery;
                date = LocalDate.parse((String) md.get("deliveryDate"));
                coupon = 10_000;
                advancePct = 50;
            }
            default -> throw new IllegalArgumentException("Unknown service type");
        }
        DatePrice datePrice = prices.datePrice(type, date);
        long dateCharge = datePrice.on(service - flat);
        service += dateCharge;
        if (dateCharge > 0) {
            b.put("dateCharge", dateCharge);
            b.put("dateReason", datePrice.reason());
            b.put("dateRate", datePrice.rate());
        }
        if ("DESIGNER_CAKE".equals(type)) b.put("serviceCharges", service);
        // The coupon codes are public and fixed; only whether one was used comes from the browser.
        long discount = shown.get("discount") instanceof Number n && n.longValue() > 0 ? Math.min(coupon, service) : 0;
        long gst = Math.round((service - discount) * GST_PCT / 100.0);
        long total = service - discount + gst;
        long advance = Math.round(total * advancePct / 100.0);
        if (shown.get("total") instanceof Number n && n.longValue() != total) {
            throw new IllegalArgumentException("The price has changed. Please refresh the page and try again");
        }
        if ((shown.get("deposit") instanceof Number n ? n.longValue() : 0) != deposit) {
            throw new IllegalArgumentException("The deposit has changed. Please refresh the page and try again");
        }
        if (deposit > 0) b.put("deposit", deposit);
        b.put("service", service);
        b.put("discount", discount);
        b.put("gst", gst);
        b.put("total", total);
        b.put("advance", advance);
        b.put("balance", total - advance);
        if (shown.get("dakshina") instanceof Number n) b.put("dakshina", n.longValue());   // information only, paid in cash
        md.put("breakdown", b);
        try {
            return new Priced(type, total, advance, JSON.writeValueAsString(md), hours, staffRoles, deposit);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid booking details");
        }
    }

    private static Item pick(Overrides prices, String kind, Map<String, Item> from, Map<String, Object> md,
                             String keyField, String labelField, String error) {
        Object key = md.get(keyField);
        Item i = key instanceof String k ? from.get(k) : null;
        if (i == null) throw new IllegalArgumentException(error);
        md.put(labelField, i.label());
        return new Item(i.label(), prices.of(kind, (String) key, i.paise()));
    }

    private static int whole(Object o, int min, int max, String error) {
        if (!(o instanceof Integer i) || i < min || i > max) throw new IllegalArgumentException(error);
        return i;
    }

    /** Both days count: delivered Monday, collected Tuesday = 2 days. */
    private static int rentalDays(Map<String, Object> md) {
        try {
            long days = ChronoUnit.DAYS.between(LocalDate.parse((String) md.get("deliveryDate")),
                    LocalDate.parse((String) md.get("pickupDate"))) + 1;
            if (days >= 1 && days <= 90) return (int) days;
        } catch (RuntimeException ignored) { }
        throw new IllegalArgumentException("Choose delivery and pickup dates, up to 90 days");
    }
}
