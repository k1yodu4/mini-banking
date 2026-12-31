package com.minibanking.customer.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.customer.dto.CustomerDtos.UpsertCustomerRequest;
import com.minibanking.customer.entity.Customer;
import com.minibanking.customer.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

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
}
