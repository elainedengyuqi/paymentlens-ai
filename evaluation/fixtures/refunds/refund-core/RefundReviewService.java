package com.blindeval.refunds.review;

import com.blindeval.refunds.rules.RefundReviewRules;
import java.util.Optional;

public class RefundReviewService {
    private final RefundReviewRules rules;

    public RefundReviewService(RefundReviewRules rules) {
        this.rules = rules;
    }

    public void reviewRefund(String regionCode, String sellerSegment, String currencyCode) {
        Optional<Boolean> enabled = rules.getReviewPolicy(regionCode, sellerSegment, currencyCode);
        if (enabled.isEmpty()) return;
        if (enabled.get()) {
            sendToManualReview();
        }
    }

    private void sendToManualReview() {
        System.out.println("Manual review requested");
    }
}
