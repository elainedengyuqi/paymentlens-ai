package com.blindeval.refunds.api;

/** Small stand-alone fixture; deliberately does not contain benchmark labels. */
public class RefundRequest {
    private String regionCode;
    private String actionType;
    private String currencyCode;
    private Seller seller;

    public String getRegionCode() { return regionCode; }
    public void setRegionCode(String value) { regionCode = value; }
    public String getActionType() { return actionType; }
    public void setActionType(String value) { actionType = value; }
    public String getCurrencyCode() { return currencyCode; }
    public void setCurrencyCode(String value) { currencyCode = value; }
    public Seller getSeller() { return seller; }
    public void setSeller(Seller value) { seller = value; }

    public static class Seller {
        private String segment;
        public String getSegment() { return segment; }
        public void setSegment(String value) { segment = value; }
    }
}
