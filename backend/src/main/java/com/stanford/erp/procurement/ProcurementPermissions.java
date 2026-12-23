package com.stanford.erp.procurement;

public final class ProcurementPermissions {
    private ProcurementPermissions() {}

    public static final String SUPPLIER_READ = "procurement.supplier.read";
    public static final String SUPPLIER_MANAGE = "procurement.supplier.manage";
    public static final String ORDER_READ = "procurement.order.read";
    public static final String ORDER_MANAGE = "procurement.order.manage";
    public static final String ORDER_APPROVE = "procurement.order.approve";
    public static final String RECEIPT_POST = "procurement.receipt.post";
    public static final String RETURN_POST = "procurement.return.post";
    public static final String SETTINGS_MANAGE = "procurement.settings.manage";
}
