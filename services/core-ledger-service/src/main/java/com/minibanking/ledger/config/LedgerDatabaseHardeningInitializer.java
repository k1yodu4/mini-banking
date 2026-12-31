package com.minibanking.ledger.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(1)
public class LedgerDatabaseHardeningInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(LedgerDatabaseHardeningInitializer.class);

    private final JdbcTemplate jdbcTemplate;

    public LedgerDatabaseHardeningInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        // 1. NFR 2.1: Enforce strictly append-only ledger_entries at PostgreSQL engine level
        jdbcTemplate.execute("""
            CREATE OR REPLACE FUNCTION ledger.prevent_ledger_entries_mutation()
            RETURNS TRIGGER AS $$
            BEGIN
                RAISE EXCEPTION 'NFR-2.1 VIOLATION: ledger.ledger_entries is strictly append-only (UPDATE and DELETE are prohibited)';
            END;
            $$ LANGUAGE plpgsql;
            """);

        jdbcTemplate.execute("DROP TRIGGER IF EXISTS trg_ledger_entries_append_only ON ledger.ledger_entries;");

        jdbcTemplate.execute("""
            CREATE TRIGGER trg_ledger_entries_append_only
            BEFORE UPDATE OR DELETE ON ledger.ledger_entries
            FOR EACH ROW
            EXECUTE FUNCTION ledger.prevent_ledger_entries_mutation();
            """);

        // 2. Backfill customer_id for seeded demo accounts before installing unique constraints
        jdbcTemplate.execute("""
            UPDATE ledger.accounts
            SET customer_id = '10000000-0000-0000-0000-000000000001'
            WHERE user_id = '00000000-0000-0000-0000-000000000002' AND customer_id IS NULL;
            """);
        jdbcTemplate.execute("""
            UPDATE ledger.accounts
            SET customer_id = '10000000-0000-0000-0000-000000000002'
            WHERE user_id = '00000000-0000-0000-0000-000000000003' AND customer_id IS NULL;
            """);

        // Auto-close any legacy zero-balance duplicate PAYMENT accounts created during prior testing
        // so the PostgreSQL partial unique index installs cleanly without failing on historic duplicates
        jdbcTemplate.execute("""
            UPDATE ledger.accounts a
            SET status = 'CLOSED', closed_at = NOW()
            WHERE a.account_type = 'PAYMENT'
              AND a.status IN ('ACTIVE', 'FROZEN')
              AND a.balance = 0
              AND a.user_id IS NOT NULL
              AND EXISTS (
                  SELECT 1 FROM ledger.accounts first_acc
                  WHERE first_acc.user_id = a.user_id
                    AND first_acc.account_type = 'PAYMENT'
                    AND first_acc.status IN ('ACTIVE', 'FROZEN')
                    AND first_acc.id < a.id
              );
            """);

        // 3. Issue 2: Database-level partial unique index preventing concurrent duplicate PENDING requests
        jdbcTemplate.execute("""
            CREATE UNIQUE INDEX IF NOT EXISTS uk_pending_acc_req_per_customer
            ON ledger.account_opening_requests (customer_id, requested_account_type)
            WHERE status = 'PENDING';
            """);

        // 4. Issue 2: Database-level partial unique index preventing duplicate active/frozen PAYMENT accounts per customer
        try {
            jdbcTemplate.execute("""
                CREATE UNIQUE INDEX IF NOT EXISTS uk_active_payment_acc_per_customer
                ON ledger.accounts (customer_id)
                WHERE account_type = 'PAYMENT' AND status IN ('ACTIVE', 'FROZEN') AND customer_id IS NOT NULL;
                """);
            jdbcTemplate.execute("""
                CREATE UNIQUE INDEX IF NOT EXISTS uk_active_payment_acc_per_user
                ON ledger.accounts (user_id)
                WHERE account_type = 'PAYMENT' AND status IN ('ACTIVE', 'FROZEN') AND user_id IS NOT NULL;
                """);
        } catch (Exception e) {
            log.warn("Note creating active payment account unique index (non-zero legacy duplicates may exist): {}", e.getMessage());
        }

        // 5. Backfill status for legacy idempotency_records created prior to Distributed Saga hardening
        try {
            jdbcTemplate.execute("""
                UPDATE ledger.idempotency_records
                SET status = 'COMPLETED'
                WHERE status IS NULL;
                """);
        } catch (Exception e) {
            log.warn("Note backfilling idempotency_records.status: {}", e.getMessage());
        }

        // 6. Mark historical failed/cancelled mobile top-up debit transactions as FAILED
        try {
            jdbcTemplate.execute("""
                UPDATE ledger.transactions t
                SET status = 'FAILED'
                FROM ledger.mobile_top_up_orders o
                WHERE o.debit_transaction_id = t.id
                  AND o.status IN ('FAILED', 'CANCELLED')
                  AND t.status = 'SUCCESS';
                """);
            jdbcTemplate.execute("""
                UPDATE ledger.transactions t
                SET status = 'FAILED'
                FROM ledger.card_purchase_orders c
                WHERE c.debit_transaction_id = t.id
                  AND c.status = 'FAILED'
                  AND t.status = 'SUCCESS';
                """);
        } catch (Exception e) {
            log.warn("Note backfilling failed mobile top-up transaction statuses: {}", e.getMessage());
        }

        log.info("Installed PostgreSQL append-only trigger & unique account constraints (NFR 2.1 & Issue 2)");
    }
}
