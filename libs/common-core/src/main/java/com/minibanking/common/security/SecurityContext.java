package com.minibanking.common.security;

import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;

public final class SecurityContext {
    private static final ThreadLocal<UserPrincipal> CURRENT_USER = new ThreadLocal<>();
    private static final ThreadLocal<String> CLIENT_IP = new ThreadLocal<>();

    private SecurityContext() {
    }

    public static void set(UserPrincipal principal, String ip) {
        CURRENT_USER.set(principal);
        CLIENT_IP.set(ip);
    }

    public static UserPrincipal get() {
        return CURRENT_USER.get();
    }

    public static String getClientIp() {
        String ip = CLIENT_IP.get();
        return ip != null ? ip : "unknown";
    }

    public static UserPrincipal requireAuthenticated() {
        UserPrincipal principal = CURRENT_USER.get();
        if (principal == null) {
            throw BusinessException.unauthorized("Yêu cầu đăng nhập để thực hiện thao tác này");
        }
        return principal;
    }

    public static UserPrincipal requireAdmin() {
        UserPrincipal principal = requireAuthenticated();
        if (principal.getRole() != Role.ADMIN) {
            throw BusinessException.forbidden("Chỉ Quản trị viên (ADMIN) mới có quyền thực hiện thao tác này");
        }
        return principal;
    }

    public static void clear() {
        CURRENT_USER.remove();
        CLIENT_IP.remove();
    }
}
