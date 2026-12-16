package com.minibanking.ledger.service;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.introspect.AnnotatedMember;
import com.fasterxml.jackson.databind.introspect.JacksonAnnotationIntrospector;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.minibanking.common.exception.BusinessException;
import com.minibanking.ledger.entity.IdempotencyRecord;
import com.minibanking.ledger.repository.IdempotencyRecordRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.PreparedStatement;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Service
public class IdempotencyService {

    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_COMPENSATED = "COMPENSATED";
    public static final String STATUS_ABORTED = "ABORTED";

    private final IdempotencyRecordRepository repository;
    private final ObjectMapper objectMapper;
    private final ObjectMapper canonicalHashMapper;
    private final JdbcTemplate jdbcTemplate;
    private final ConcurrentHashMap<String, ReentrantLock> localStripedLocks = new ConcurrentHashMap<>();

    @Autowired
    public IdempotencyService(IdempotencyRecordRepository repository,
                              ObjectMapper objectMapper,
                              JdbcTemplate jdbcTemplate) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.canonicalHashMapper = buildCanonicalHashMapper();
    }

    public IdempotencyService(IdempotencyRecordRepository repository, ObjectMapper objectMapper) {
        this(repository, objectMapper, null);
    }

    private static ObjectMapper buildCanonicalHashMapper() {
        SimpleModule canonicalNumbers = new SimpleModule("CanonicalIdempotencyHashModule");
        canonicalNumbers.addSerializer(BigDecimal.class, new JsonSerializer<>() {
            @Override
            public void serialize(BigDecimal value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
                if (value == null) {
                    gen.writeNull();
                } else {
                    String normalized = value.compareTo(BigDecimal.ZERO) == 0
                            ? "0"
                            : value.stripTrailingZeros().toPlainString();
                    gen.writeString(normalized);
                }
            }
        });

        ObjectMapper mapper = JsonMapper.builder()
                .findAndAddModules()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false)
                .addModule(canonicalNumbers)
                .build();

        mapper.setAnnotationIntrospector(new JacksonAnnotationIntrospector() {
            @Override
            public boolean hasIgnoreMarker(AnnotatedMember m) {
                return m.hasAnnotation(IdempotencyIgnore.class) || super.hasIgnoreMarker(m);
            }
        });
        return mapper;
    }

    /**
     * Acquires a PostgreSQL transaction-scoped advisory lock on (actorId, cleanKey),
     * serializing concurrent duplicate requests as well as late-arriving requests racing
     * against Saga compensation / tombstone writes.
     */
    public void acquireScopedLock(String actorId, String cleanKey) {
        if (jdbcTemplate != null) {
            jdbcTemplate.execute((ConnectionCallback<Void>) conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT pg_advisory_xact_lock(hashtext(?), hashtext(?))")) {
                    ps.setString(1, actorId);
                    ps.setString(2, cleanKey);
                    ps.execute();
                }
                return null;
            });
        }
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

        ReentrantLock jvmLock = jdbcTemplate == null
                ? localStripedLocks.computeIfAbsent(actorId + "|" + cleanKey, k -> new ReentrantLock())
                : null;
        if (jvmLock != null) {
            jvmLock.lock();
        }
        try {
            acquireScopedLock(actorId, cleanKey);

            Optional<IdempotencyRecord> existingOpt = repository.findByIdempotencyKeyAndActorId(cleanKey, actorId);
            if (existingOpt.isPresent()) {
                IdempotencyRecord existing = existingOpt.get();
                String recStatus = existing.getStatus();
                if (STATUS_ABORTED.equals(recStatus) || STATUS_COMPENSATED.equals(recStatus)) {
                    throw BusinessException.conflict("SAGA_ALREADY_COMPENSATED",
                            "Giao dịch này đã bị hủy hoặc hoàn trả bù trừ tự động do quá thời gian chờ");
                }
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
                repository.saveAndFlush(IdempotencyRecord.builder()
                        .idempotencyKey(cleanKey)
                        .actorId(actorId)
                        .endpoint(endpoint)
                        .requestHash(reqHash)
                        .responseBody(serialized)
                        .status(STATUS_COMPLETED)
                        .build());
            } catch (Exception e) {
                throw new IllegalStateException("Failed to persist idempotency record", e);
            }

            return result;
        } finally {
            if (jvmLock != null) {
                jvmLock.unlock();
            }
        }
    }

    public Optional<IdempotencyRecord> findRecordLocked(String idempotencyKey, String actorId) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw BusinessException.badRequest("MISSING_IDEMPOTENCY_KEY", "Thiếu Idempotency-Key");
        }
        String cleanKey = idempotencyKey.trim();
        acquireScopedLock(actorId, cleanKey);
        return repository.findByIdempotencyKeyAndActorId(cleanKey, actorId);
    }

    public <T> T deserializeResponse(String responseJson, Class<T> responseType) {
        try {
            return objectMapper.readValue(responseJson, responseType);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to deserialize cached idempotent response", e);
        }
    }

    public IdempotencyRecord saveRecord(String idempotencyKey,
                                        String actorId,
                                        String endpoint,
                                        String requestHash,
                                        Object responsePayload,
                                        String status) {
        try {
            String serialized = responsePayload != null ? objectMapper.writeValueAsString(responsePayload) : "{}";
            return repository.saveAndFlush(IdempotencyRecord.builder()
                    .idempotencyKey(idempotencyKey.trim())
                    .actorId(actorId)
                    .endpoint(endpoint)
                    .requestHash(requestHash)
                    .responseBody(serialized)
                    .status(status)
                    .build());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to save idempotency record", e);
        }
    }

    public IdempotencyRecord updateStatus(IdempotencyRecord record, String newStatus) {
        record.setStatus(newStatus);
        return repository.saveAndFlush(record);
    }

    public String computeHash(String endpoint, Object payload) {
        try {
            String json = payload != null ? canonicalHashMapper.writeValueAsString(payload) : "";
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((endpoint + "|" + json).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
