package com.blindeval.refunds.rules;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class RefundReviewRules {
    private final Map<String, Boolean> reviewByKey = new HashMap<>();

    public RefundReviewRules() {
        reviewByKey.put("US|SMB|USD", true);
        reviewByKey.put("US|ENTERPRISE|USD", false);
    }

    public Optional<Boolean> getReviewPolicy(String region, String segment, String currency) {
        if (isMissing(region) || isMissing(segment) || isMissing(currency)) {
            return Optional.empty();
        }
        String key = region + "|" + segment + "|" + currency;
        return Optional.ofNullable(reviewByKey.get(key));
    }

    private boolean isMissing(String value) {
        return value == null || value.isBlank();
    }
}
