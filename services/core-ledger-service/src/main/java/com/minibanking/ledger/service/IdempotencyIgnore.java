package com.minibanking.ledger.service;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks transient / per-attempt fields (such as one-time OTP stepUpJti or display hints)
 * that must still be serialized in HTTP JSON payloads, but excluded when computing
 * canonical request hashes for idempotency comparison.
 */
@Target({ElementType.FIELD, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface IdempotencyIgnore {
}
