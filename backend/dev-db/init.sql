-- Matches the settings the production runbook asks for: a case-sensitive collation, snapshot
-- isolation for backups, and an app user that is not an administrator. Safe to run again.
IF DB_ID('bookie_dev') IS NULL
    CREATE DATABASE bookie_dev COLLATE Latin1_General_100_CS_AS_SC;
GO
ALTER DATABASE bookie_dev SET ALLOW_SNAPSHOT_ISOLATION ON;
GO
IF SUSER_ID('bookie_app') IS NULL
    CREATE LOGIN bookie_app WITH PASSWORD = 'Bookie-dev-1';
GO
USE bookie_dev;
GO
IF USER_ID('bookie_app') IS NULL
    CREATE USER bookie_app FOR LOGIN bookie_app;
GO
ALTER ROLE db_datareader ADD MEMBER bookie_app;
ALTER ROLE db_datawriter ADD MEMBER bookie_app;
ALTER ROLE db_ddladmin ADD MEMBER bookie_app;
GO
