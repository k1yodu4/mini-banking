package com.minibanking.customer.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.customer.dto.CustomerDtos.UpsertCustomerRequest;
import com.minibanking.customer.entity.Customer;
import com.minibanking.customer.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/customers")
public class CustomerController {

    private final CustomerService customerService;

    public CustomerController(CustomerService customerService) {
        this.customerService = customerService;
    }

    @GetMapping("/me")
    public ApiResponse<Customer> getMyProfile() {
        return ApiResponse.ok(customerService.getMyProfile().orElse(null));
    }

    @PutMapping("/me")
    public ApiResponse<Customer> upsertMyProfile(@Valid @RequestBody UpsertCustomerRequest req) {
        return ApiResponse.ok("Lưu hồ sơ khách hàng thành công", customerService.upsertMyProfile(req));
    }

    @GetMapping
    public ApiResponse<PageResponse<Customer>> listCustomers(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(customerService.listAll(keyword, page, size));
    }

    @PostMapping
    public ApiResponse<Customer> adminCreate(@Valid @RequestBody UpsertCustomerRequest req) {
        return ApiResponse.ok("Tạo hồ sơ khách hàng thành công", customerService.adminCreate(req));
    }

    @GetMapping("/{id}")
    public ApiResponse<Customer> getById(@PathVariable UUID id) {
        return ApiResponse.ok(customerService.getById(id));
    }

    @PutMapping("/{id}")
    public ApiResponse<Customer> adminUpdate(@PathVariable UUID id,
                                             @Valid @RequestBody UpsertCustomerRequest req) {
        return ApiResponse.ok("Cập nhật hồ sơ khách hàng thành công", customerService.adminUpdate(id, req));
    }
}
