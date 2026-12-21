package com.minibanking.auth.controller;

import com.minibanking.auth.dto.AuthDtos.*;
import com.minibanking.auth.service.AuthService;
import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.common.enums.Role;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users")
public class UserAdminController {

    private final AuthService authService;

    public UserAdminController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping
    public ApiResponse<PageResponse<UserDto>> listUsers(
            @RequestParam(name = "role", required = false) Role role,
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResponse.ok(authService.listUsers(role, keyword, page, size));
    }

    @PostMapping
    public ApiResponse<UserDto> createUser(@Valid @RequestBody AdminCreateUserRequest req) {
        return ApiResponse.ok("Tạo người dùng thành công", authService.adminCreateUser(req));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<UserDto> updateStatus(@PathVariable(name = "id") UUID id,
                                             @Valid @RequestBody UpdateUserStatusRequest req) {
        return ApiResponse.ok("Cập nhật trạng thái thành công", authService.adminUpdateStatus(id, req));
    }

    @PatchMapping("/{id}/role")
    public ApiResponse<UserDto> updateRole(@PathVariable(name = "id") UUID id,
                                           @Valid @RequestBody UpdateUserRoleRequest req) {
        return ApiResponse.ok("Cập nhật vai trò thành công", authService.adminUpdateRole(id, req));
    }

    @PostMapping("/{id}/reset-2fa")
    public ApiResponse<UserDto> resetUser2fa(@PathVariable(name = "id") UUID id) {
        return ApiResponse.ok("Đã cấp lại 2FA thành công. Người dùng có thể quét mã QR mới 1 lần khi đăng nhập.",
                authService.adminApproveTotpReset(id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteUser(@PathVariable(name = "id") UUID id) {
        authService.adminDeleteUser(id);
        return ApiResponse.ok("Đã xóa tài khoản người dùng thành công", null);
    }
}
