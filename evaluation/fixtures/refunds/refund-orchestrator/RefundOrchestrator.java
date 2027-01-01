package com.blindeval.refunds.orchestrator;

import com.blindeval.refunds.api.RefundRequest;
import com.blindeval.refunds.review.RefundReviewService;

/** Feature-specific route is visible in source, not a runtime deployment assertion. */
public class RefundOrchestrator {
    private final RefundReviewService service;

    public RefundOrchestrator(RefundReviewService service) {
        this.service = service;
    }

    public void submitRefund(RefundRequest request) {
        String regionCode = request.getRegionCode();
        String currencyCode = request.getCurrencyCode();
        String sellerSegment = request.getSeller() == null
            ? null : request.getSeller().getSegment();

        if ("US".equals(regionCode) && "REFUND".equals(request.getActionType())) {
            invokeReview(regionCode, sellerSegment, currencyCode);
        }
    }

    private void invokeReview(String regionCode, String sellerSegment, String currencyCode) {
        service.reviewRefund(regionCode, sellerSegment, currencyCode);
    }
}
