package com.stanford.erp.inventory;

public final class InventoryPermissions {
    private InventoryPermissions() {}

    public static final String PRODUCT_READ = "inventory.product.read";
    public static final String PRODUCT_MANAGE = "inventory.product.manage";
    public static final String STOCK_READ = "inventory.stock.read";
    public static final String STOCK_POST = "inventory.stock.post";
    public static final String STOCK_ADJUST = "inventory.stock.adjust";
    public static final String COST_READ = "inventory.cost.read";
    public static final String COST_ADJUST = "inventory.cost.adjust";
    public static final String COUNT_READ = "inventory.count.read";
    public static final String COUNT_RECORD = "inventory.count.record";
    public static final String COUNT_APPROVE = "inventory.count.approve";
    public static final String SETTINGS_MANAGE = "inventory.settings.manage";
}