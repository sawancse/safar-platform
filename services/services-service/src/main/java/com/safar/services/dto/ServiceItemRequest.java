package com.safar.services.dto;

import java.util.List;
import java.util.Map;

public record ServiceItemRequest(
        String title,
        String heroPhotoUrl,
        List<String> photos,
        String descriptionMd,
        Long basePricePaise,
        Map<String, Object> options,                  // serialized to options_json JSONB
        List<String> occasionTags,
        Integer leadTimeHours,
        Integer displayOrder,
        Long depositPaise                             // V40: refundable deposit per unit (appliance rentals); 0 clears
) {
    /** Pre-V40 shape (no deposit). */
    public ServiceItemRequest(String title, String heroPhotoUrl, List<String> photos, String descriptionMd,
                              Long basePricePaise, Map<String, Object> options, List<String> occasionTags,
                              Integer leadTimeHours, Integer displayOrder) {
        this(title, heroPhotoUrl, photos, descriptionMd, basePricePaise, options, occasionTags,
                leadTimeHours, displayOrder, null);
    }
}
