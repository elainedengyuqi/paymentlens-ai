package com.paymentlens.paymentapi;

public class PaymentRequest {

    private DebtorAgent debtorAgent;

    private String countryCode;

    private String currencyCode;

    private String paymentType;

    public String getPaymentType() {
        return paymentType;
    }

    public void setPaymentType(String paymentType) {
        this.paymentType = paymentType;
    }

    public DebtorAgent getDebtorAgent() {
        return debtorAgent;
    }

    public void setDebtorAgent(DebtorAgent debtorAgent) {
        this.debtorAgent = debtorAgent;
    }

    public String getCountryCode() {
    return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public String getCurrencyCode() {
        return currencyCode;
    }

    public void setCurrencyCode(String currencyCode) {
        this.currencyCode = currencyCode;
    }

    public static class DebtorAgent {

        private String bankCode;

        // Optional field in the API contract
        private String cityCode;

        public String getBankCode() {
            return bankCode;
        }

        public String getCityCode() {
            return cityCode;
        }

        public void setCityCode(String cityCode) {
            this.cityCode = cityCode;
        }
    }
}