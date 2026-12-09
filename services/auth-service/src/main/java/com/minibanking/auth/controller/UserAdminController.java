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
            @RequestParam(required = false) Role role,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(authService.listUsers(role, keyword, page, size));
    }

    @PostMapping
    public ApiResponse<UserDto> createUser(@Valid @RequestBody AdminCreateUserRequest req) {
        return ApiResponse.ok("Tạo người dùng thành công", authService.adminCreateUser(req));
    }

    @PatchMapping("/{id}/status")
    public ApiResponse<UserDto> updateStatus(@PathVariable UUID id,
                                             @Valid @RequestBody UpdateUserStatusRequest req) {
        return ApiResponse.ok("Cập nhật trạng thái thành công", authService.adminUpdateStatus(id, req));
    }

    @PatchMapping("/{id}/role")
    public ApiResponse<UserDto> updateRole(@PathVariable UUID id,
                                           @Valid @RequestBody UpdateUserRoleRequest req) {
        return ApiResponse.ok("Cập nhật vai trò thành công", authService.adminUpdateRole(id, req));
    }
}
