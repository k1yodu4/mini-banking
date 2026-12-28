package com.minibanking.customer.service;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.dto.PageResponse;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.customer.dto.CustomerDtos.InternalEkycRegisterRequest;
import com.minibanking.customer.dto.CustomerDtos.KycMediaMetadataDto;
import com.minibanking.customer.dto.CustomerDtos.UpsertCustomerRequest;
import com.minibanking.customer.entity.Customer;
import com.minibanking.customer.entity.KycMediaAsset;
import com.minibanking.customer.repository.CustomerRepository;
import com.minibanking.customer.repository.KycMediaAssetRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class CustomerService {

    private final CustomerRepository customerRepository;
    private final KycMediaAssetRepository mediaRepository;
    private final KycEncryptionService encryptionService;
    private final AuditClient auditClient;

    public CustomerService(CustomerRepository customerRepository,
                           KycMediaAssetRepository mediaRepository,
                           KycEncryptionService encryptionService,
                           AuditClient auditClient) {
        this.customerRepository = customerRepository;
        this.mediaRepository = mediaRepository;
        this.encryptionService = encryptionService;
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

    public PageResponse<CustomerSummaryDto> listAll(String keyword, int page, int size) {
        SecurityContext.requireAdmin();
        Page<Customer> result = customerRepository.searchCustomers(
                keyword,
                PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100), Sort.by(Sort.Direction.DESC, "createdAt"))
        );
        List<CustomerSummaryDto> dtos = result.getContent().stream()
                .map(this::toSummaryDto)
                .toList();
        return PageResponse.<CustomerSummaryDto>builder()
                .content(dtos)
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

    @Transactional
    public void adminDelete(UUID id) {
        SecurityContext.requireAdmin();
        Customer existing = customerRepository.findById(id)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy hồ sơ khách hàng"));
        Map<String, Object> oldSnap = snapshot(existing);

        List<KycMediaAsset> assets = mediaRepository.findByCustomerId(id);
        if (!assets.isEmpty()) {
            mediaRepository.deleteAll(assets);
        }
        customerRepository.delete(existing);

        auditClient.logAction("CUSTOMER_DELETED", "CUSTOMER", id.toString(),
                oldSnap, null, "Quản trị viên xóa hồ sơ khách hàng " + existing.getFullName());
    }

    // --- eKYC Registration & Encrypted Media Vault (Issue 9) ---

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
                .phone(req.getPhone() != null ? req.getPhone().trim() : null)
                .email(req.getEmail() != null ? req.getEmail().trim() : null)
                .address(req.getAddress() != null ? req.getAddress().trim() : null)
                .kycStatus("VERIFIED")
                .faceMatchScore(req.getFaceMatchScore())
                .livenessActions(req.getLivenessActions())
                .kycVerifiedAt(Instant.now())
                .build();
        created = customerRepository.save(created);

        saveEncryptedDataUrl(created.getId(), "CCCD_FRONT", req.getCccdFrontBase64(), "image/jpeg");
        saveEncryptedDataUrl(created.getId(), "LIVE_SELFIE", req.getLiveSelfieBase64(), "image/jpeg");
        saveEncryptedDataUrl(created.getId(), "LIVENESS_VIDEO", req.getLivenessVideoBase64(), "video/webm");

        auditClient.logExplicit(
                req.getFullName(), "CUSTOMER", SecurityContext.getClientIp(),
                "CUSTOMER_EKYC_VERIFIED", "CUSTOMER", created.getId().toString(),
                null, snapshot(created), "SUCCESS",
                String.format("Hoàn tất định danh eKYC (Face Match: %.1f%%, Liveness: %s, AES-256-GCM encrypted)",
                        req.getFaceMatchScore() != null ? req.getFaceMatchScore() : 0.0,
                        req.getLivenessActions())
        );

        return toSummaryDto(created);
    }

    public List<KycMediaMetadataDto> listEncryptedMediaMetadata(UUID customerId) {
        SecurityContext.requireAdmin();
        if (!customerRepository.existsById(customerId)) {
            throw BusinessException.notFound("Không tìm thấy hồ sơ khách hàng");
        }
        return mediaRepository.findByCustomerId(customerId).stream()
                .map(a -> KycMediaMetadataDto.builder()
                        .id(a.getId())
                        .mediaType(a.getMediaType())
                        .contentType(a.getContentType())
                        .encryptionAlgorithm(a.getEncryptionAlgorithm())
                        .sha256Checksum(a.getSha256Checksum())
                        .originalSizeBytes(a.getOriginalSizeBytes())
                        .createdAt(a.getCreatedAt())
                        .build())
                .toList();
    }

    public record DecryptedMedia(byte[] bytes, String contentType) {}

    public DecryptedMedia viewDecryptedMediaAsAdmin(UUID customerId, String mediaType) {
        UserPrincipal admin = SecurityContext.requireAdmin();
        String normType = mediaType.trim().toUpperCase();

        KycMediaAsset asset = mediaRepository.findByCustomerIdAndMediaType(customerId, normType)
                .orElseThrow(() -> BusinessException.notFound("Không tìm thấy dữ liệu eKYC loại " + normType));

        byte[] decrypted = (asset.getEncryptedData() != null && asset.getEncryptedData().length > 0)
                ? encryptionService.decrypt(asset.getEncryptedData())
                : encryptionService.decryptFromStore(asset.getEncryptedFilePath());

        auditClient.logAction(
                "KYC_ENCRYPTED_MEDIA_VIEWED",
                "CUSTOMER",
                customerId.toString(),
                null,
                Map.of("mediaType", normType, "viewedBy", admin.getUsername()),
                "Quản trị viên giải mã & xem tệp định danh eKYC (" + normType + ")"
        );

        return new DecryptedMedia(decrypted, asset.getContentType());
    }

    // --- Internal Master Source-of-Truth Lookups (Issue 4) ---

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
                .hasEncryptedMedia(mediaRepository.existsByCustomerId(c.getId()))
                .build();
    }

    private void saveEncryptedDataUrl(UUID customerId, String mediaType, String base64OrDataUrl, String defaultContentType) {
        if (base64OrDataUrl == null || base64OrDataUrl.isBlank()) {
            return;
        }
        String contentType = defaultContentType;
        String rawB64 = base64OrDataUrl.trim();
        if (rawB64.startsWith("data:")) {
            int commaIdx = rawB64.indexOf(',');
            if (commaIdx > 0) {
                String header = rawB64.substring(5, commaIdx);
                int semiIdx = header.indexOf(';');
                if (semiIdx > 0) {
                    contentType = header.substring(0, semiIdx);
                }
                rawB64 = rawB64.substring(commaIdx + 1);
            }
        }
        byte[] plainBytes = Base64.getDecoder().decode(rawB64);
        if (plainBytes.length == 0) {
            return;
        }
        byte[] encryptedBytes = encryptionService.encrypt(plainBytes);
        String checksum = encryptionService.sha256Hex(plainBytes);

        KycMediaAsset asset = mediaRepository.findByCustomerIdAndMediaType(customerId, mediaType)
                .orElseGet(() -> KycMediaAsset.builder()
                        .customerId(customerId)
                        .mediaType(mediaType)
                        .build());
        asset.setContentType(contentType);
        asset.setEncryptedData(encryptedBytes);
        asset.setEncryptedFilePath(null);
        asset.setEncryptionAlgorithm("AES-256-GCM");
        asset.setSha256Checksum(checksum);
        asset.setOriginalSizeBytes(plainBytes.length);
        mediaRepository.save(asset);
    }

    private Customer upsertForUserId(UUID userId, UpsertCustomerRequest req) {
        Optional<Customer> existingOpt = customerRepository.findByUserId(userId);
        if (existingOpt.isPresent()) {
            return updateExisting(existingOpt.get(), req);
        }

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
        String cccd = (req.getNationalId() != null && !req.getNationalId().trim().isEmpty())
                ? req.getNationalId().trim()
                : null;
        if (cccd != null && customerRepository.existsByNationalIdAndIdNot(cccd, existing.getId())) {
            throw BusinessException.conflict("DUPLICATE_NATIONAL_ID", "Số CCCD/CMND này đã thuộc về khách hàng khác");
        }
        String phone = (req.getPhone() != null && !req.getPhone().trim().isEmpty())
                ? req.getPhone().trim()
                : null;
        if (phone != null && customerRepository.existsByPhoneAndIdNot(phone, existing.getId())) {
            throw BusinessException.conflict("DUPLICATE_PHONE", "Số điện thoại này đã thuộc về khách hàng khác");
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
        map.put("faceMatchScore", c.getFaceMatchScore());
        return map;
    }
}
