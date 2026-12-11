package com.minibanking.common.security;

import com.minibanking.common.enums.Role;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserPrincipal {
    private UUID userId;
    private UUID customerId;
    private String username;
    private Role role;
    private String ipAddress;

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
