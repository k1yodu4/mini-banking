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
        // NFR 2.1: Enforce strictly append-only ledger_entries at PostgreSQL engine level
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

        log.info("Installed PostgreSQL append-only trigger on ledger.ledger_entries (NFR 2.1)");
    }
}
