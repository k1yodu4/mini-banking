package com.minibanking.customer.service;

import com.minibanking.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.UUID;

@Service
public class KycEncryptionService {
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    private final SecretKey secretKey;
    private final Path storageRoot;
    private final SecureRandom secureRandom = new SecureRandom();

    public KycEncryptionService(
            @Value("${app.kyc.encryption-key}") String rawKey,
            @Value("${app.kyc.storage-dir:./data/kyc-encrypted}") String storageDir) {
        if (rawKey == null || rawKey.trim().length() < 16) {
            throw new IllegalArgumentException(
                    "KYC_ENCRYPTION_KEY must be configured in .env / environment (at least 16 characters)");
        }
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = sha256.digest(rawKey.getBytes(StandardCharsets.UTF_8));
            this.secretKey = new SecretKeySpec(keyBytes, "AES");
            this.storageRoot = Paths.get(storageDir).toAbsolutePath().normalize();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize AES-256-GCM KYC encryption service", e);
        }
    }

    public byte[] encrypt(byte[] plainBytes) {
        try {
            byte[] iv = new byte[GCM_IV_LENGTH];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plainBytes);

            ByteBuffer payload = ByteBuffer.allocate(GCM_IV_LENGTH + cipherText.length);
            payload.put(iv);
            payload.put(cipherText);
            return payload.array();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to encrypt KYC media asset", e);
        }
    }

    public byte[] decrypt(byte[] allBytes) {
        try {
            if (allBytes == null || allBytes.length <= GCM_IV_LENGTH) {
                throw new IllegalStateException("Corrupted encrypted KYC data");
            }
            byte[] iv = new byte[GCM_IV_LENGTH];
            byte[] cipherText = new byte[allBytes.length - GCM_IV_LENGTH];
            System.arraycopy(allBytes, 0, iv, 0, GCM_IV_LENGTH);
            System.arraycopy(allBytes, GCM_IV_LENGTH, cipherText, 0, cipherText.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return cipher.doFinal(cipherText);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to decrypt KYC media asset", e);
        }
    }

    public String encryptAndStore(UUID customerId, String mediaType, byte[] plainBytes) {
        try {
            byte[] payload = encrypt(plainBytes);
            Path custDir = storageRoot.resolve(customerId.toString());
            Files.createDirectories(custDir);
            Path targetFile = custDir.resolve(mediaType.toLowerCase() + ".enc");
            Files.write(targetFile, payload);
            return targetFile.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to store encrypted KYC media asset", e);
        }
    }

    public byte[] decryptFromStore(String encryptedFilePath) {
        if (encryptedFilePath == null || encryptedFilePath.isBlank()) {
            throw BusinessException.notFound("Không tìm thấy dữ liệu định danh mã hóa");
        }
        try {
            Path filePath = Paths.get(encryptedFilePath).toAbsolutePath().normalize();
            if (!filePath.startsWith(storageRoot) || !Files.exists(filePath)) {
                throw BusinessException.notFound("Không tìm thấy tệp định danh mã hóa trên máy chủ");
            }
            return decrypt(Files.readAllBytes(filePath));
        } catch (BusinessException be) {
            throw be;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to decrypt KYC media asset", e);
        }
    }

    public String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
