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
public class JwtClaims {
    private String jti;
    private UUID userId;
    private UUID customerId;
    private String username;
    private Role role;
    private String tokenType; // ACCESS, STEP_UP_OTP
    private String otpScope;  // TRANSFER, SAVING_SETTLE, ANY
}
