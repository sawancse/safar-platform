package com.safar.services.dto;

import java.util.List;

/** Optional body of the rate endpoints: photos and videos uploaded with the review. */
public record ReviewMediaRequest(List<String> photoUrls, List<String> videoUrls) {}
