-- Oracle Database Setup for Order Management System
-- Run this as SYSDBA first

-- Enable supplemental logging (required for Debezium)
ALTER DATABASE ADD SUPPLEMENTAL LOG DATA;
ALTER DATABASE ADD SUPPLEMENTAL LOG DATA (ALL) COLUMNS;

-- Create user for Debezium CDC access (in CDB root to avoid ORA-65040)
-- This user needs to be created at CDB level for LogMiner access
CREATE USER c##debeziumuser IDENTIFIED BY debeziumpass CONTAINER=ALL;
GRANT CONNECT TO c##debeziumuser CONTAINER=ALL;
GRANT CREATE SESSION TO c##debeziumuser CONTAINER=ALL;
GRANT SET CONTAINER TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$DATABASE TO c##debeziumuser CONTAINER=ALL;
GRANT FLASHBACK ANY TABLE TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ANY TABLE TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT_CATALOG_ROLE TO c##debeziumuser CONTAINER=ALL;
GRANT EXECUTE_CATALOG_ROLE TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ANY TRANSACTION TO c##debeziumuser CONTAINER=ALL;
GRANT LOGMINING TO c##debeziumuser CONTAINER=ALL;
GRANT CREATE TABLE TO c##debeziumuser CONTAINER=ALL;
GRANT LOCK ANY TABLE TO c##debeziumuser CONTAINER=ALL;
GRANT CREATE SEQUENCE TO c##debeziumuser CONTAINER=ALL;
GRANT EXECUTE ON DBMS_LOGMNR TO c##debeziumuser CONTAINER=ALL;
GRANT EXECUTE ON DBMS_LOGMNR_D TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$LOG TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$LOG_HISTORY TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$LOGMNR_LOGS TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$LOGMNR_CONTENTS TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$LOGMNR_PARAMETERS TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$LOGFILE TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$ARCHIVED_LOG TO c##debeziumuser CONTAINER=ALL;
GRANT SELECT ON V_$ARCHIVE_DEST_STATUS TO c##debeziumuser CONTAINER=ALL;
GRANT UNLIMITED TABLESPACE TO c##debeziumuser CONTAINER=ALL;

ALTER SESSION SET CONTAINER = XEPDB1;

-- Create user
CREATE USER orderuser IDENTIFIED BY orderpass;
GRANT CONNECT, RESOURCE TO orderuser;
GRANT CREATE SESSION TO orderuser;
GRANT UNLIMITED TABLESPACE TO orderuser;

-- Grant permissions for CDC (LogMiner)
GRANT SELECT ANY TRANSACTION TO orderuser;
GRANT FLASHBACK ANY TABLE TO orderuser;
GRANT SELECT ANY TABLE TO orderuser;
GRANT LOCK ANY TABLE TO orderuser;
GRANT CREATE TABLE TO orderuser;
GRANT ALTER ANY TABLE TO orderuser;
GRANT SELECT_CATALOG_ROLE TO orderuser;
GRANT EXECUTE_CATALOG_ROLE TO orderuser;
GRANT SELECT ANY DICTIONARY TO orderuser;
GRANT LOGMINING TO orderuser;
--GRANT SELECT ON orderuser.orders TO c##debeziumuser;

-- Enable supplemental logging (required for Debezium)
ALTER DATABASE ADD SUPPLEMENTAL LOG DATA;
ALTER DATABASE ADD SUPPLEMENTAL LOG DATA (ALL) COLUMNS;

-- Connect as orderuser and create table
-- The application will create the table automatically, but you can create it manually:

CREATE TABLE orderuser.orders (
    id VARCHAR2(255) PRIMARY KEY,
    customer_id VARCHAR2(255) NOT NULL,
    product_id VARCHAR2(255) NOT NULL,
    quantity NUMBER(10) NOT NULL,
    total_amount NUMBER(10,2) NOT NULL,
    state VARCHAR2(50) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL
);

-- Enable supplemental logging for the orders table (REQUIRED for Debezium CDC)
ALTER TABLE orderuser.orders ADD SUPPLEMENTAL LOG DATA (ALL) COLUMNS;

-- Create indexes for better query performance
CREATE INDEX idx_orders_customer_id ON orderuser.orders(customer_id);
CREATE INDEX idx_orders_state ON orderuser.orders(state);
CREATE INDEX idx_orders_created_at ON orderuser.orders(created_at);

-- Sample data (optional)
/*
INSERT INTO orders (id, customer_id, product_id, quantity, total_amount, state, created_at, updated_at)
VALUES ('test-001', 'CUST001', 'PROD001', 2, 99.99, 'CREATED', SYSTIMESTAMP, SYSTIMESTAMP);

COMMIT;
*/

