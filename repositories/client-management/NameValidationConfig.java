package com.paymentlens.cms;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class NameValidationConfig {

    private final Map<String, Boolean> configurations =
        new HashMap<>();

    public NameValidationConfig() {

        // Example configuration for Vietnam IBFT
        configurations.put(
            "VN|HANOI|VND",
            true
        );

        configurations.put(
            "VN|HCMC|VND",
            false
        );
    }

    public Optional<Boolean> getNameValidationStatus(
        String country,
        String city,
        String currency
    ) {

        // All three parameters are needed for this lookup
        if (isBlank(country)
                || isBlank(city)
                || isBlank(currency)) {

            return Optional.empty();
        }

        String key = country + "|" + city + "|" + currency;

        return Optional.ofNullable(configurations.get(key));
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}