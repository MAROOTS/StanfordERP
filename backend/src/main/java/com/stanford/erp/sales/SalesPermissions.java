package com.stanford.erp.sales;

public final class SalesPermissions {
    private SalesPermissions() {}

    public static final String CUSTOMER_READ = "sales.customer.read";
    public static final String CUSTOMER_MANAGE = "sales.customer.manage";
    public static final String PRICE_READ = "sales.price.read";
    public static final String PRICE_MANAGE = "sales.price.manage";
    public static final String ORDER_READ = "sales.order.read";
    public static final String ORDER_MANAGE = "sales.order.manage";
    public static final String SHIPMENT_POST = "sales.shipment.post";
}
