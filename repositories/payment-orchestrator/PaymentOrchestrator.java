package com.paymentlens.orchestrator;

import com.paymentlens.paymentapi.PaymentRequest;
import com.paymentlens.scpay.VietnamIbftPreprocessor;

public class PaymentOrchestrator {

    private final VietnamIbftPreprocessor vietnamIbftPreprocessor;

    public PaymentOrchestrator(VietnamIbftPreprocessor vietnamIbftPreprocessor) {
        this.vietnamIbftPreprocessor = vietnamIbftPreprocessor;
    }

    public void processPayment(PaymentRequest request) {

        String countryCode = request.getCountryCode();
        String currencyCode = request.getCurrencyCode();

        String cityCode = request.getDebtorAgent() == null
            ? null
            : request.getDebtorAgent().getCityCode();

        // Pass all three lookup parameters to SCPAY Core.
        // No mandatory validation is performed here.

        // Fictional route: only VN IBFT invokes this name-validation flow.
        // Other markets/types intentionally skip the VN-specific preprocessor.
        if ("VN".equals(countryCode) && "IBFT".equals(request.getPaymentType())) {
            invokeScpayCore(
                countryCode,
                cityCode,
                currencyCode
            );
        } else {
            System.out.println("VN IBFT Name Validation route not selected.");
        }
    }

    private void invokeScpayCore(
        String countryCode,
        String cityCode,
        String currencyCode
    ) {
        vietnamIbftPreprocessor.process(
            countryCode,
            cityCode,
            currencyCode
        );
    }
}