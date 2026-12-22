package com.minibanking.customer.service;

import com.minibanking.common.audit.AuditClient;
import com.minibanking.common.dto.CustomerSummaryDto;
import com.minibanking.common.enums.Role;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.common.security.SecurityContext;
import com.minibanking.common.security.UserPrincipal;
import com.minibanking.customer.dto.CustomerDtos.InternalEkycRegisterRequest;
import com.minibanking.customer.entity.Customer;
import com.minibanking.customer.entity.KycMediaAsset;
import com.minibanking.customer.repository.CustomerRepository;
import com.minibanking.customer.repository.KycMediaAssetRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class CustomerEkycAndSecurityTest {

    private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID USER1_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID USER2_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");

    @TempDir
    Path tempVaultDir;

    private KycEncryptionService encryptionService;
    private CustomerRepository customerRepo;
    private KycMediaAssetRepository mediaRepo;
    private CustomerService customerService;

    private final Map<UUID, Customer> customers = new ConcurrentHashMap<>();
    private final List<KycMediaAsset> mediaAssets = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() {
        customers.clear();
        mediaAssets.clear();

        encryptionService = new KycEncryptionService("TestAes256GcmMasterKey2026!", tempVaultDir.toString());

        customerRepo = mock(CustomerRepository.class);
        when(customerRepo.findById(any(UUID.class))).thenAnswer(i -> Optional.ofNullable(customers.get(i.<UUID>getArgument(0))));
        when(customerRepo.existsById(any(UUID.class))).thenAnswer(i -> customers.containsKey(i.<UUID>getArgument(0)));
        when(customerRepo.findByUserId(any(UUID.class))).thenAnswer(i ->
                customers.values().stream().filter(c -> i.getArgument(0).equals(c.getUserId())).findFirst());
        when(customerRepo.existsByNationalId(anyString())).thenAnswer(i ->
                customers.values().stream().anyMatch(c -> i.getArgument(0).equals(c.getNationalId())));
        when(customerRepo.save(any(Customer.class))).thenAnswer(i -> {
            Customer c = i.getArgument(0);
            if (c.getId() == null) {
                c.setId(UUID.randomUUID());
            }
            customers.put(c.getId(), c);
            return c;
        });

        mediaRepo = mock(KycMediaAssetRepository.class);
        when(mediaRepo.save(any(KycMediaAsset.class))).thenAnswer(i -> {
            KycMediaAsset a = i.getArgument(0);
            if (a.getId() == null) {
                a.setId(UUID.randomUUID());
            }
            mediaAssets.removeIf(existing -> existing.getId().equals(a.getId()));
            mediaAssets.add(a);
            return a;
        });
        when(mediaRepo.existsByCustomerId(any(UUID.class))).thenAnswer(i ->
                mediaAssets.stream().anyMatch(a -> i.getArgument(0).equals(a.getCustomerId())));
        when(mediaRepo.findByCustomerIdAndMediaType(any(UUID.class), anyString())).thenAnswer(i -> {
            UUID cid = i.getArgument(0);
            String type = i.getArgument(1);
            return mediaAssets.stream()
                    .filter(a -> cid.equals(a.getCustomerId()) && type.equals(a.getMediaType()))
                    .findFirst();
        });

        AuditClient noOpAudit = new AuditClient("http://127.0.0.1:0", "sec") {
            @Override
            public void logExplicit(String actor, String role, String ipAddress, String action,
                                    String targetEntity, String targetId, Object oldObj, Object newObj,
                                    String status, String description) {}
        };

        customerService = new CustomerService(customerRepo, mediaRepo, encryptionService, noOpAudit);
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
    }

    @Test
    void aes256GcmEncryption_roundTripsPlaintextAndDetectsCiphertextTampering() throws Exception {
        UUID custId = UUID.randomUUID();
        byte[] original = "FAKE-CCCD-JPEG-BINARY-PAYLOAD-2026".getBytes(StandardCharsets.UTF_8);

        // 1. Direct DB byte[] round-trip & tamper detection
        byte[] encryptedDbBytes = encryptionService.encrypt(original);
        assertFalse(Arrays.equals(original, encryptedDbBytes), "Encrypted byte[] for PostgreSQL must be ciphertext");
        byte[] decryptedDbBytes = encryptionService.decrypt(encryptedDbBytes);
        assertArrayEquals(original, decryptedDbBytes);
        assertEquals(encryptionService.sha256Hex(original), encryptionService.sha256Hex(decryptedDbBytes));

        byte[] tamperedDb = Arrays.copyOf(encryptedDbBytes, encryptedDbBytes.length);
        tamperedDb[tamperedDb.length - 1] ^= 0x01;
        assertThrows(IllegalStateException.class, () -> encryptionService.decrypt(tamperedDb));

        // 2. Legacy disk storage fallback still works safely
        String encPath = encryptionService.encryptAndStore(custId, "CCCD_FRONT", original);
        byte[] onDisk = Files.readAllBytes(Path.of(encPath));
        assertFalse(Arrays.equals(original, onDisk), "Stored file on disk must be encrypted ciphertext");

        byte[] decrypted = encryptionService.decryptFromStore(encPath);
        assertArrayEquals(original, decrypted);

        // Flip 1 bit in the ciphertext -> AES-GCM authentication tag MUST detect tampering and fail!
        onDisk[onDisk.length - 1] ^= 0x01;
        Files.write(Path.of(encPath), onDisk);
        assertThrows(IllegalStateException.class, () -> encryptionService.decryptFromStore(encPath));
    }

    @Test
    void registerWithEncryptedEkyc_storesEncryptedAssetsAndBlocksDuplicateNationalId() {
        byte[] imgBytes = "SAMPLE-IMAGE-DATA".getBytes(StandardCharsets.UTF_8);
        String b64 = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(imgBytes);

        InternalEkycRegisterRequest req1 = InternalEkycRegisterRequest.builder()
                .userId(USER1_ID)
                .nationalId("001200012345")
                .fullName("Nguyen Van An")
                .faceMatchScore(89.5)
                .livenessActions("BLINK,TURN_LEFT")
                .cccdFrontBase64(b64)
                .liveSelfieBase64(b64)
                .build();

        CustomerSummaryDto created = customerService.registerWithEncryptedEkyc(req1);
        assertTrue(created.isHasEncryptedMedia());

        // Duplicate CCCD for another user must be rejected with 409 DUPLICATE_NATIONAL_ID
        InternalEkycRegisterRequest dupReq = InternalEkycRegisterRequest.builder()
                .userId(USER2_ID)
                .nationalId("001200012345")
                .fullName("Nguoi Khac")
                .faceMatchScore(91.0)
                .livenessActions("BLINK")
                .cccdFrontBase64(b64)
                .liveSelfieBase64(b64)
                .build();
        BusinessException dupEx = assertThrows(BusinessException.class, () ->
                customerService.registerWithEncryptedEkyc(dupReq));
        assertEquals("DUPLICATE_NATIONAL_ID", dupEx.getErrorCode());

        // Customer cannot view another customer's profile (IDOR) nor decrypt admin KYC vault (RBAC)
        SecurityContext.set(UserPrincipal.builder()
                .userId(USER2_ID).username("customer2").role(Role.CUSTOMER).build(), "127.0.0.1");
        assertEquals(403, assertThrows(BusinessException.class, () -> customerService.getById(created.getId())).getHttpStatus());
        assertEquals(403, assertThrows(BusinessException.class, () ->
                customerService.viewDecryptedMediaAsAdmin(created.getId(), "CCCD_FRONT")).getHttpStatus());

        // Admin CAN decrypt and view the exact original media bytes
        SecurityContext.set(UserPrincipal.builder()
                .userId(ADMIN_ID).username("admin").role(Role.ADMIN).build(), "127.0.0.1");
        CustomerService.DecryptedMedia media = customerService.viewDecryptedMediaAsAdmin(created.getId(), "CCCD_FRONT");
        assertArrayEquals(imgBytes, media.bytes());
        assertEquals("image/jpeg", media.contentType());
    }
}
