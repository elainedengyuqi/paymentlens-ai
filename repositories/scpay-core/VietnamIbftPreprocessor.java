package com.paymentlens.scpay;

import com.paymentlens.cms.NameValidationConfig;
import java.util.Optional;

public class VietnamIbftPreprocessor {

    private final NameValidationConfig config;

    public VietnamIbftPreprocessor(
        NameValidationConfig config
    ) {
        this.config = config;
    }

    public void process(
        String countryCode,
        String cityCode,
        String currencyCode
    ) {

        // Step 1: Retrieve Name Validation configuration
        Optional<Boolean> nameValidationEnabled =
            config.getNameValidationStatus(
                countryCode,
                cityCode,
                currencyCode
            );

        // Step 2: Handle unavailable configuration
        if (nameValidationEnabled.isEmpty()) {
            System.out.println(
                "Transaction stuck in Preprocessor: "
                + "Name Validation configuration unavailable"
            );
            return;
        }

        // Step 3: Decide whether to call NAPAS
        if (nameValidationEnabled.get()) {
            sendBeneEnquiryToNapas();
        } else {
            System.out.println(
                "Name Validation disabled. "
                + "Skipping NAPAS Bene Enquiry."
            );
        }
    }

    private void sendBeneEnquiryToNapas() {
        System.out.println(
            "Sending Bene Enquiry to NAPAS..."
        );
    }
}