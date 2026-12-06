package com.stanford.erp.platform.security;

/** Lets platform code check permissions without depending on the identity module. */
public interface PermissionChecker {
    void require(String permissionCode);
}