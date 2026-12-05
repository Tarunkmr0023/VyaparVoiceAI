package com.vyaparvoice.security;

import java.util.UUID;

public record AuthenticatedStorePrincipal(
    UUID storeId,
    String loginEmail
) {
}
