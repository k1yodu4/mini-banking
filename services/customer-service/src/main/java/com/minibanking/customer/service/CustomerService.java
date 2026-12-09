package com.minibanking.customer.service;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.customer.dto.CustomerDtos.UpsertCustomerRequest;
import com.minibanking.customer.entity.Customer;
import com.minibanking.customer.repository.CustomerRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class CustomerService {

    private final CustomerRepository customerRepository;
    private final AuditClient auditClient;

    public CustomerService(CustomerRepository customerRepository, AuditClient auditClient) {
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
        return upsertForUserId(principal.getUserId(), req);
    }

    public PageResponse<Customer> listAll(String keyword, int page, int size) {
        SecurityContext.requireAdmin();
        Page<Customer> result = customerRepository.searchCustomers(
                keyword,
                PageRequest.of(page, Math.min(size, 100), Sort.by(Sort.Direction.DESC, "createdAt"))
        );
        return PageResponse.<Customer>builder()
                .content(result.getContent())
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(result.getTotalPages())
                .build();
    }

    public Customer getById(UUID id) {
        UserPrincipal principal = SecurityContext.requireAuthenticated();
        Customer customer = customerRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy hồ sơ khách hàng"));
        if (!principal.isAdmin() && !principal.getUserId().equals(customer.getUserId())) {
            throw BusinessException.forbidden("Không có quyền truy cập hồ sơ khách hàng này");
        }
        return customer;
    }

    @Transactional
    public Customer adminCreate(UpsertCustomerRequest req) {
        SecurityContext.requireAdmin();
        if (req.getUserId() == null) {
            throw BusinessException.badRequest("MISSING_USER_ID", "Cần chỉ định userId khi tạo hồ sơ khách hàng");
        }
        return upsertForUserId(req.getUserId(), req);
    }

    @Transactional
    public Customer adminUpdate(UUID id, UpsertCustomerRequest req) {
        SecurityContext.requireAdmin();
        Customer existing = customerRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy hồ sơ khách hàng"));
        return updateExisting(existing, req);
    }

    private Customer upsertForUserId(UUID userId, UpsertCustomerRequest req) {
        Optional<Customer> existingOpt = customerRepository.findByUserId(userId);
        if (existingOpt.isPresent()) {
            return updateExisting(existingOpt.get(), req);
        }

        String cccd = req.getNationalId().trim();
        if (customerRepository.existsByNationalId(cccd)) {
            throw BusinessException.conflict("DUPLICATE_NATIONAL_ID", "Số CCCD/CMND này đã được đăng ký cho hồ sơ khác");
        }

        Customer created = Customer.builder()
                .userId(userId)
                .nationalId(cccd)
                .fullName(req.getFullName().trim())
                .dateOfBirth(req.getDateOfBirth())
                .phone(req.getPhone() != null ? req.getPhone().trim() : null)
                .email(req.getEmail() != null ? req.getEmail().trim() : null)
                .address(req.getAddress() != null ? req.getAddress().trim() : null)
                .kycStatus("VERIFIED")
                .build();
        customerRepository.save(created);

        auditClient.logAction("CUSTOMER_CREATED", "CUSTOMER", created.getId().toString(),
                null, snapshot(created), "Tạo mới hồ sơ khách hàng " + created.getFullName());
        return created;
    }

    private Customer updateExisting(Customer existing, UpsertCustomerRequest req) {
        String cccd = req.getNationalId().trim();
        if (customerRepository.existsByNationalIdAndIdNot(cccd, existing.getId())) {
            throw BusinessException.conflict("DUPLICATE_NATIONAL_ID", "Số CCCD/CMND này đã thuộc về khách hàng khác");
        }

        Map<String, Object> oldSnap = snapshot(existing);

        existing.setNationalId(cccd);
        existing.setFullName(req.getFullName().trim());
        existing.setDateOfBirth(req.getDateOfBirth());
        existing.setPhone(req.getPhone() != null ? req.getPhone().trim() : null);
        existing.setEmail(req.getEmail() != null ? req.getEmail().trim() : null);
        existing.setAddress(req.getAddress() != null ? req.getAddress().trim() : null);
        customerRepository.save(existing);

        Map<String, Object> newSnap = snapshot(existing);
        auditClient.logAction("CUSTOMER_UPDATED", "CUSTOMER", existing.getId().toString(),
                oldSnap, newSnap, "Cập nhật hồ sơ khách hàng " + existing.getFullName());
        return existing;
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
