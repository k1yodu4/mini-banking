package com.minibanking.customer.controller;

import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.customer.dto.CustomerDtos.KycMediaMetadataDto;
import com.minibanking.customer.dto.CustomerDtos.UpsertCustomerRequest;
import com.minibanking.customer.entity.Customer;
import com.minibanking.customer.service.CustomerService;
import com.minibanking.customer.service.CustomerService.DecryptedMedia;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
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
    public ApiResponse<PageResponse<CustomerSummaryDto>> listCustomers(
            @RequestParam(name = "keyword", required = false) String keyword,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return ApiResponse.ok(customerService.listAll(keyword, page, size));
    }

    @PostMapping
    public ApiResponse<Customer> adminCreate(@Valid @RequestBody UpsertCustomerRequest req) {
        return ApiResponse.ok("Tạo hồ sơ khách hàng thành công", customerService.adminCreate(req));
    }

    @GetMapping("/{id}")
    public ApiResponse<Customer> getById(@PathVariable(name = "id") UUID id) {
        return ApiResponse.ok(customerService.getById(id));
    }

    @PutMapping("/{id}")
    public ApiResponse<Customer> adminUpdate(@PathVariable(name = "id") UUID id,
                                             @Valid @RequestBody UpsertCustomerRequest req) {
        return ApiResponse.ok("Cập nhật hồ sơ khách hàng thành công", customerService.adminUpdate(id, req));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> adminDelete(@PathVariable(name = "id") UUID id) {
        customerService.adminDelete(id);
        return ApiResponse.ok("Đã xóa hồ sơ khách hàng thành công", null);
    }

    @GetMapping("/{id}/kyc-media")
    public ApiResponse<List<KycMediaMetadataDto>> listKycMedia(@PathVariable(name = "id") UUID id) {
        return ApiResponse.ok(customerService.listEncryptedMediaMetadata(id));
    }

    @GetMapping("/{id}/kyc-media/{mediaType}")
    public ResponseEntity<byte[]> viewEncryptedKycMedia(@PathVariable(name = "id") UUID id,
                                                        @PathVariable(name = "mediaType") String mediaType) {
        DecryptedMedia media = customerService.viewDecryptedMediaAsAdmin(id, mediaType);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store, no-cache, must-revalidate, private")
                .header("Pragma", "no-cache")
                .contentType(MediaType.parseMediaType(media.contentType()))
                .body(media.bytes());
    }
}
