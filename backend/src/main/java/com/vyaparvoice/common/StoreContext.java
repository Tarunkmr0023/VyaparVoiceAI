package com.vyaparvoice.common;

import java.util.UUID;

public record StoreContext(
    UUID storeId,
    String actorName,
    String actorRole,
    String source
) {
    public static final String ROLE_OWNER = "OWNER";
    public static final String ROLE_STAFF = "STAFF";

    public boolean isOwner() {
        return ROLE_OWNER.equalsIgnoreCase(actorRole);
    }
}
