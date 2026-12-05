package com.company.crm.dto.customer;

/** Current database authorization projection; never cached. */
public record CustomerVisibility(String id, Integer version, String ownerId, String ownerName) {}
