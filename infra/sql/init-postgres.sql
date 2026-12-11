-- =========================================================================
-- Mini-Banking PostgreSQL Initialization Script (Target VM: 10.253.1.147)
-- =========================================================================
-- 1. Create database (run connected to 'postgres' database if not yet created):
-- CREATE DATABASE mini_banking ENCODING 'UTF8';

-- 2. Connect to 'mini_banking' database (\c mini_banking) and create 5 isolated schemas:
CREATE SCHEMA IF NOT EXISTS auth;
CREATE SCHEMA IF NOT EXISTS customer;
CREATE SCHEMA IF NOT EXISTS ledger;
CREATE SCHEMA IF NOT EXISTS saving;
CREATE SCHEMA IF NOT EXISTS audit;

-- Note:
-- - Each microservice also runs `CREATE SCHEMA IF NOT EXISTS <schema>` automatically on startup.
-- - `core-ledger-service` automatically installs the PostgreSQL BEFORE UPDATE OR DELETE trigger
--   on `ledger.ledger_entries` to enforce strict append-only immutability (NFR 2.1).
