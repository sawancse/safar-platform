package com.safar.services.dto;

import com.safar.services.entity.ChefProfile;
import org.springframework.beans.BeanUtils;

/**
 * What other people may see of a cook's profile. Works on a copy, so the stored record is never
 * touched. Same JSON shape as {@link ChefProfile}, with the private fields empty.
 */
public final class PublicChefProfile {

    private PublicChefProfile() {}

    /** For anyone: no contact, ID, bank or referral details. */
    public static ChefProfile of(ChefProfile chef) {
        ChefProfile p = withContact(chef);
        p.setPhone(null);
        p.setEmail(null);
        return p;
    }

    /** For people entitled to contact the cook: phone and email stay, the rest is still private. */
    public static ChefProfile withContact(ChefProfile chef) {
        ChefProfile p = new ChefProfile();
        BeanUtils.copyProperties(chef, p);
        p.setIdProofType(null);
        p.setIdProofNumber(null);
        p.setBankAccountName(null);
        p.setBankAccountNumber(null);
        p.setBankIfsc(null);
        p.setReferralCode(null);
        p.setReferredBy(null);
        p.setReferralCount(null);
        p.setReferralEarningsPaise(null);
        return p;
    }
}
