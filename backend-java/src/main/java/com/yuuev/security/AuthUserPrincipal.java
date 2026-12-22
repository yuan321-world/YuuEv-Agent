package com.yuuev.security;

import java.security.Principal;

public record AuthUserPrincipal(Long userId, String username) implements Principal {

    @Override
    public String getName() {
        return username;
    }
}
