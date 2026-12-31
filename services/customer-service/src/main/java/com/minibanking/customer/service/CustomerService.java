package com.minibanking.customer.service;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.customer.dto.CustomerDtos.InternalEkycRegisterRequest;
import com.minibanking.customer.dto.CustomerDtos.UpsertCustomerRequest;
import com.minibanking.customer.entity.Customer;
import com.minibanking.customer.repository.CustomerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class CustomerService {

    private final CustomerRepository customerRepository;
    private final AuditClient auditClient;

    public CustomerService(CustomerRepository customerRepository,
                           AuditClient auditClient) {
        this.customerRepository = customerRepository;
        this.auditClient = auditClient;
    }

    public Optional<Customer> getMyProfile() {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        return customerRepository.findByUserId(principal.getUserId());
    }

    @Transactional
    public Customer upsertMyProfile(UpsertCustomerRequest req) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        Optional<Customer> existingOpt = customerRepository.findByUserId(principal.getUserId());
        if (existingOpt.isPresent()) {
            Customer existing = existingOpt.get();
            Map<String, Object> oldSnap = snapshot(existing);
            String phone = (req.getPhone() != null && !req.getPhone().trim().isEmpty()) ? req.getPhone().trim() : null;
            if (phone != null && customerRepository.existsByPhoneAndIdNot(phone, existing.getId())) {
                throw BusinessException.conflict("DUPLICATE_PHONE", "Số điện thoại này đã được đăng ký cho một tài khoản khác");
            }
            if (req.getFullName() != null && !req.getFullName().isBlank()) {
                existing.setFullName(req.getFullName().trim());
            }
            existing.setDateOfBirth(req.getDateOfBirth());
            existing.setPhone(phone);
            existing.setEmail(req.getEmail() != null ? req.getEmail().trim() : null);
            existing.setAddress(req.getAddress() != null ? req.getAddress().trim() : null);
            customerRepository.save(existing);
            auditClient.logAction("UPDATE_PROFILE", "CUSTOMER", existing.getId().toString(),
                    oldSnap, snapshot(existing), "Khách hàng cập nhật thông tin hồ sơ cá nhân");
            return existing;
        }
        return upsertForUserId(principal.getUserId(), req);
    }

    // --- Internal Customer Registration (phone OTP flow) ---

    @Transactional
    public CustomerSummaryDto registerWithEncryptedEkyc(InternalEkycRegisterRequest req) {
        String cccd = (req.getNationalId() != null && !req.getNationalId().trim().isEmpty())
                ? req.getNationalId().trim()
                : null;
        if (cccd != null && customerRepository.existsByNationalId(cccd)) {
            throw BusinessException.conflict("DUPLICATE_NATIONAL_ID",
                    "Số CCCD/CMND " + cccd + " đã được đăng ký cho một tài khoản khác");
        }
        String phone = (req.getPhone() != null && !req.getPhone().trim().isEmpty())
                ? req.getPhone().trim()
                : null;
        if (phone != null && customerRepository.existsByPhone(phone)) {
            throw BusinessException.conflict("DUPLICATE_PHONE",
                    "Số điện thoại " + phone + " đã được đăng ký cho một tài khoản khác");
        }
        if (customerRepository.findByUserId(req.getUserId()).isPresent()) {
            throw BusinessException.conflict("DUPLICATE_CUSTOMER", "Hồ sơ khách hàng đã tồn tại cho người dùng này");
        }

        Customer created = Customer.builder()
                .userId(req.getUserId())
                .nationalId(cccd)
                .fullName(req.getFullName().trim())
                .dateOfBirth(req.getDateOfBirth())
                .phone(phone)
                .email(req.getEmail() != null ? req.getEmail().trim() : null)
                .address(req.getAddress() != null ? req.getAddress().trim() : null)
                .kycStatus("VERIFIED")
                .kycVerifiedAt(Instant.now())
                .build();
        created = customerRepository.save(created);

        auditClient.logExplicit(
                req.getFullName(), "CUSTOMER", SecurityContext.getClientIp(),
                "CUSTOMER_REGISTERED", "CUSTOMER", created.getId().toString(),
                null, snapshot(created), "SUCCESS",
                "Hoàn tất tạo hồ sơ khách hàng qua xác minh số điện thoại"
        );

        return toSummaryDto(created);
    }

    // --- Internal Master Source-of-Truth Lookups ---

    public boolean existsByPhone(String phone) {
        if (phone == null || phone.trim().isEmpty()) {
            return false;
        }
        return customerRepository.existsByPhone(phone.trim());
    }

    public Optional<CustomerSummaryDto> findSummaryById(UUID customerId) {
        return customerRepository.findById(customerId).map(this::toSummaryDto);
    }

    public Optional<CustomerSummaryDto> findSummaryByUserId(UUID userId) {
        return customerRepository.findByUserId(userId).map(this::toSummaryDto);
    }

    public Map<UUID, CustomerSummaryDto> batchSummariesByCustomerIds(Collection<UUID> customerIds) {
        if (customerIds == null || customerIds.isEmpty()) {
            return Map.of();
        }
        return customerRepository.findAllById(customerIds).stream()
                .map(this::toSummaryDto)
                .collect(Collectors.toMap(CustomerSummaryDto::getId, d -> d, (a, b) -> a));
    }

    public Map<UUID, CustomerSummaryDto> batchSummariesByUserIds(Collection<UUID> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        return customerRepository.findByUserIdIn(userIds).stream()
                .map(this::toSummaryDto)
                .collect(Collectors.toMap(CustomerSummaryDto::getUserId, d -> d, (a, b) -> a));
    }

    public CustomerSummaryDto toSummaryDto(Customer c) {
        return CustomerSummaryDto.builder()
                .id(c.getId())
                .userId(c.getUserId())
                .customerCode(c.getCustomerCode())
                .nationalId(c.getNationalId())
                .fullName(c.getFullName())
                .dateOfBirth(c.getDateOfBirth())
                .phone(c.getPhone())
                .email(c.getEmail())
                .address(c.getAddress())
                .kycStatus(c.getKycStatus())
                .faceMatchScore(c.getFaceMatchScore())
                .hasEncryptedMedia(false)
                .build();
    }

    private Customer upsertForUserId(UUID userId, UpsertCustomerRequest req) {
        String cccd = (req.getNationalId() != null && !req.getNationalId().trim().isEmpty())
                ? req.getNationalId().trim()
                : null;
        if (cccd != null && customerRepository.existsByNationalId(cccd)) {
            throw BusinessException.conflict("DUPLICATE_NATIONAL_ID", "Số CCCD/CMND này đã được đăng ký cho hồ sơ khác");
        }
        String phone = (req.getPhone() != null && !req.getPhone().trim().isEmpty())
                ? req.getPhone().trim()
                : null;
        if (phone != null && customerRepository.existsByPhone(phone)) {
            throw BusinessException.conflict("DUPLICATE_PHONE", "Số điện thoại này đã được đăng ký cho hồ sơ khác");
        }

        Customer created = Customer.builder()
                .userId(userId)
                .nationalId(cccd)
                .fullName(req.getFullName().trim())
                .dateOfBirth(req.getDateOfBirth())
                .phone(phone)
                .email(req.getEmail() != null ? req.getEmail().trim() : null)
                .address(req.getAddress() != null ? req.getAddress().trim() : null)
                .kycStatus("VERIFIED")
                .build();
        customerRepository.save(created);

        auditClient.logAction("CUSTOMER_CREATED", "CUSTOMER", created.getId().toString(),
                null, snapshot(created), "Tạo mới hồ sơ khách hàng " + created.getFullName());
        return created;
    }

    private Map<String, Object> snapshot(Customer c) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", c.getId());
        map.put("customerCode", c.getCustomerCode());
        map.put("nationalId", c.getNationalId());
        map.put("fullName", c.getFullName());
        map.put("dateOfBirth", c.getDateOfBirth() != null ? c.getDateOfBirth().toString() : null);
        map.put("phone", c.getPhone());
        map.put("email", c.getEmail());
        map.put("address", c.getAddress());
        return map;
    }
}
