package com.minibanking.ledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.ledger.entity.IdempotencyRecord;
import com.minibanking.ledger.repository.IdempotencyRecordRepository;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import java.util.function.Supplier;

@Service
public class IdempotencyService {

    private final IdempotencyRecordRepository repository;
    private final ObjectMapper objectMapper;

    public IdempotencyService(IdempotencyRecordRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public <T> T executeIdempotent(String idempotencyKey,
                                   String actorId,
                                   String endpoint,
                                   Object requestPayload,
                                   Class<T> responseType,
                                   Supplier<T> action) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY",
                    "Bắt buộc truyền header Idempotency-Key cho giao dịch tài chính (NFR 2.3)");
        }
        String cleanKey = idempotencyKey.trim();
        String reqHash = computeHash(endpoint, requestPayload);

        Optional<IdempotencyRecord> existingOpt = repository.findByIdempotencyKeyAndActorId(cleanKey, actorId);
        if (existingOpt.isPresent()) {
            IdempotencyRecord existing = existingOpt.get();
            if (!existing.getRequestHash().equals(reqHash)) {
                throw BusinessException.conflict("IDEMPOTENCY_KEY_CONFLICT",
                        "Idempotency-Key này đã được sử dụng cho một nội dung giao dịch khác");
            }
            try {
                return objectMapper.readValue(existing.getResponseBody(), responseType);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to deserialize cached idempotent response", e);
            }
        }

        T result = action.get();

        try {
            String serialized = objectMapper.writeValueAsString(result);
            repository.save(IdempotencyRecord.builder()
                    .idempotencyKey(cleanKey)
                    .actorId(actorId)
                    .endpoint(endpoint)
                    .requestHash(reqHash)
                    .responseBody(serialized)
                    .build());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to persist idempotency record", e);
        }

        return result;
    }

    private String computeHash(String endpoint, Object payload) {
        try {
            String json = payload != null ? objectMapper.writeValueAsString(payload) : "";
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((endpoint + "|" + json).getBytes(StandardCharsets.UTF_8));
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
