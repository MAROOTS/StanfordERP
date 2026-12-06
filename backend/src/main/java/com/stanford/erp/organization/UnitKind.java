package com.stanford.erp.organization;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The four company-owned structure types. The table name comes from this enum, never from user input. */
public enum UnitKind {
    BRANCH("branches", "branches", false, false),
    DEPARTMENT("departments", "departments", true, false),
    COST_CENTER("cost_centers", "cost-centers", false, false),
    WAREHOUSE("warehouses", "warehouses", true, true);

    private final String table;
    private final String path;
    private final boolean hasBranch;
    private final boolean hasAddress;

    UnitKind(String table, String path, boolean hasBranch, boolean hasAddress) {
        this.table = table;
        this.path = path;
        this.hasBranch = hasBranch;
        this.hasAddress = hasAddress;
    }

    public String table() { return table; }
    public boolean hasBranch() { return hasBranch; }
    public boolean hasAddress() { return hasAddress; }

    public static UnitKind fromPath(String path) {
        for (UnitKind k : values()) {
            if (k.path.equals(path)) {
                return k;
            }
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}