package com.safar.user.agreement;

import com.safar.user.agreement.PartnerAgreement.PartnerType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Renders the partner agreement text. Changing the wording means bumping
 * {@link #VERSION}: partners then get the new version to sign, and every signed copy
 * keeps the exact text they accepted.
 *
 * The wording is a plain-English starting point, not legal advice: it should be
 * reviewed by a lawyer before it is relied on.
 */
@Component
public class PartnerAgreementTemplate {

    public static final String VERSION = "2026-12-v1";

    /** What we know about the partner when the agreement is made. Any field may be null. */
    public record Details(String partnerName, String businessName, String panMasked, String address,
                          String phone, String email, String serviceLabel) {}

    private final String companyName;
    private final String companyAddress;
    private final String jurisdiction;

    public PartnerAgreementTemplate(
            @Value("${partner-agreement.company.legal-name:BhramanKaro}") String companyName,
            @Value("${partner-agreement.company.address:}") String companyAddress,
            @Value("${partner-agreement.jurisdiction:}") String jurisdiction) {
        this.companyName = companyName;
        this.companyAddress = companyAddress;
        this.jurisdiction = jurisdiction;
    }

    public String title(PartnerType type) {
        return switch (type) {
            case HOST -> "Host Partner Agreement";
            case VENDOR -> "Service Partner Agreement";
            case DRIVER -> "Driver Partner Agreement";
        };
    }

    public String render(PartnerType type, String referenceNo, Details d, LocalDate date) {
        StringBuilder h = new StringBuilder(12_000);
        h.append("<article class=\"partner-agreement\">");
        h.append("<h1>").append(title(type)).append("</h1>");
        h.append("<p class=\"meta\">Reference ").append(e(referenceNo)).append(" · Version ").append(VERSION)
                .append(" · Dated ").append(date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))).append("</p>");

        h.append("<h2>1. Parties</h2><p>This agreement is between <strong>").append(e(companyName)).append("</strong>");
        if (!companyAddress.isBlank()) h.append(", ").append(e(companyAddress));
        h.append(", which runs the BhramanKaro platform at bhramankaro.com and its apps (the <em>Company</em>), and:</p><ul>");
        h.append(li("Name", d.partnerName()));
        h.append(li("Business name", d.businessName()));
        h.append(li("PAN", d.panMasked()));
        h.append(li("Address", d.address()));
        h.append(li("Phone", d.phone()));
        h.append(li("Email", d.email()));
        h.append("</ul><p>(the <em>Partner</em>).</p>");

        h.append("<h2>2. What this agreement covers</h2><p>The Partner offers ")
                .append(switch (type) {
                    case HOST -> "accommodation (homes, rooms, PG beds or other stays)";
                    case VENDOR -> "services" + (d.serviceLabel() != null ? " (" + e(d.serviceLabel()) + ")" : "");
                    case DRIVER -> "driver services: driving a customer's own vehicle";
                })
                .append(" to customers through the platform. The Company runs the marketplace, takes bookings and payments, "
                        + "and supports customers. The Partner, not the Company, provides the stay or service and is responsible for it.</p>");

        h.append("<h2>3. Identity and documents</h2><p>The Partner confirms that the identity, address, bank and licence "
                + "details given to the Company are true and their own, and agrees that the Company may verify them with "
                + "government records (for example PAN, Aadhaar, driving licence and GST records) through its verification "
                + "partners. The Partner will update these details within 7 days if they change, and keep licences valid.</p>");

        h.append("<h2>4. Listings and standards</h2><ul>");
        h.append("<li>Descriptions, photos, prices, availability and rules must be accurate and kept up to date.</li>");
        h.append("<li>The Partner will provide what was booked, on time, and treat every customer with respect, without "
                + "discrimination or harassment of any kind.</li>");
        switch (type) {
            case HOST -> h.append("<li>The Partner owns the property or has the owner's written permission to let it, and holds "
                    + "any registration the local authority requires.</li>"
                    + "<li>The Partner checks guests' ID at check-in and, for foreign guests, files Form C with the Foreigners "
                    + "Regional Registration Office as the law requires.</li>"
                    + "<li>The property must be safe and clean, with working locks, basic fire safety and a first-aid kit; no "
                    + "hidden cameras in private areas and no charges beyond those shown at booking.</li>");
            case VENDOR -> h.append("<li>The Partner holds every licence the service needs (for example FSSAI for food) and "
                    + "keeps it valid.</li>"
                    + "<li>Work is done with care and to a professional standard, using safe materials and equipment. "
                    + "Any staff the Partner sends are the Partner's responsibility.</li>");
            case DRIVER -> h.append("<li>The Partner (and every driver an agency Partner sends) holds a valid driving licence for "
                    + "the vehicle class, renews it before it expires, and has police verification.</li>"
                    + "<li>No driving under the influence of alcohol or drugs, no mobile phone use while driving, and full "
                    + "compliance with traffic laws. Fines caused by the driver are the Partner's to pay.</li>"
                    + "<li>The customer's vehicle is to be used only for the booked trip and looked after; any accident or "
                    + "damage must be reported to the customer and the Company at once.</li>");
        }
        h.append("</ul>");

        h.append("<h2>5. Prices, payments and payouts</h2><p>Customers pay through the platform. The Company collects these "
                + "payments on the Partner's behalf and pays them out to the Partner's verified bank account on the payout "
                + "schedule shown in the Partner dashboard, after deducting the Company's commission and fees shown there at "
                + "the time of each booking, and any tax the law requires the Company to collect or deduct. The Partner will not "
                + "ask customers to pay outside the platform for bookings made through it.</p>");

        h.append("<h2>6. Cancellations and refunds</h2><p>The cancellation policy shown to the customer at booking applies. If "
                + "the Partner cancels or does not provide what was booked, the Company may refund the customer and recover "
                + "that amount, and any reasonable cost of rebooking, from the Partner's payouts.</p>");

        h.append("<h2>7. Taxes</h2><p>The Partner is responsible for their own income tax and GST. Where the law requires it "
                + "(for example TCS under the GST law or TDS under section 194-O of the Income-tax Act), the Company will "
                + "collect or deduct tax from payouts and give the Partner the details for their returns.</p>");

        h.append("<h2>8. Customer data</h2><p>The Partner will use customers' personal data only to deliver the booking, keep "
                + "it secure, and not share or reuse it, in line with the Digital Personal Data Protection Act, 2023. The "
                + "Company handles the Partner's data as described in its Privacy Policy.</p>");

        h.append("<h2>9. Responsibility</h2><p>The Partner is responsible for the stay or service they provide and will "
                + "compensate the Company for claims, penalties and costs caused by the Partner's breach of this agreement, "
                + "negligence or breaking the law. The Company is not liable for indirect losses, and its total liability to "
                + "the Partner is limited to the commission it earned from the Partner in the three months before the claim.</p>");

        h.append("<h2>10. Suspension and ending the agreement</h2><p>Either party may end this agreement with 15 days' notice. "
                + "The Company may suspend or remove listings at once for fraud, safety concerns, failed verification or serious "
                + "customer complaints. Bookings already confirmed, payouts due and sections 6 to 9 survive the end of the "
                + "agreement.</p>");

        h.append("<h2>11. Changes</h2><p>The Company may update these terms with at least 15 days' notice. The Partner will be "
                + "asked to accept the new version; if they do not, they may end the agreement under section 10.</p>");

        h.append("<h2>12. Law and disputes</h2><p>This agreement is governed by the laws of India. The parties will first try to "
                + "settle any dispute through good-faith discussion for 30 days. After that, the courts at ")
                .append(jurisdiction.isBlank() ? "the place of the Company's registered office" : e(jurisdiction))
                .append(" have exclusive jurisdiction.</p>");

        h.append("<h2>13. Electronic acceptance</h2><p>The Partner accepts this agreement electronically by typing their full "
                + "name and confirming. That acceptance is valid under the Information Technology Act, 2000. The Company keeps a "
                + "record of the accepted text, its fingerprint (SHA-256), the time and the device details.</p>");
        h.append("</article>");
        return h.toString();
    }

    private static String li(String label, String value) {
        return value == null || value.isBlank() ? "" : "<li>" + label + ": " + e(value) + "</li>";
    }

    private static String e(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s);
    }
}
