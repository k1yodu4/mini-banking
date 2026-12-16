package com.minibanking.saving.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
public class SavingSagaRecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(SavingSagaRecoveryScheduler.class);

    private final SavingService savingService;
    private final Duration graceWindow;

    public SavingSagaRecoveryScheduler(
            SavingService savingService,
            @Value("${app.saga.recovery-grace-seconds:15}") long graceSeconds) {
        this.savingService = savingService;
        this.graceWindow = Duration.ofSeconds(Math.max(1, graceSeconds));
    }

    @Scheduled(
            fixedDelayString = "${app.saga.recovery-interval-ms:10000}",
            initialDelayString = "${app.saga.recovery-initial-delay-ms:5000}"
    )
    public void reconcileStuckSagas() {
        try {
            savingService.recoverStuckSagas(graceWindow);
        } catch (Exception e) {
            log.warn("Saga recovery sweep encountered transient error: {}", e.getMessage());
        }
    }
}
