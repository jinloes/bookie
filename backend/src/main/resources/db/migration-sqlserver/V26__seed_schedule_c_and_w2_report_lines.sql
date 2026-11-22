-- SQL Server counterpart to H2 V26__seed_schedule_c_and_w2_report_lines.sql.

UPDATE crm
SET crm.report_line = CASE
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SERVICE_INCOME'
        THEN N'Part I, Line 1'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'ADVERTISING'
        THEN N'Line 8'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SCHEDULE_C_CAR_AND_TRUCK'
        THEN N'Line 9'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SCHEDULE_C_CONTRACT_LABOR'
        THEN N'Line 11'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'INSURANCE'
        THEN N'Line 15'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'LEGAL_AND_PROFESSIONAL'
        THEN N'Line 17'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SCHEDULE_C_OFFICE_EXPENSE'
        THEN N'Line 18'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'REPAIRS_AND_MAINTENANCE'
        THEN N'Line 21'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SUPPLIES'
        THEN N'Line 22'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'UTILITIES'
        THEN N'Line 25'
    WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'OTHER_EXPENSE'
        THEN N'Line 27a'
    WHEN rp.profile_key = 'W2' AND nc.category_key = 'WAGES'
        THEN N'Form W-2, Box 1'
    WHEN rp.profile_key = 'W2' AND nc.category_key = 'REIMBURSEMENT'
        THEN N'Accountable plan reimbursement'
    WHEN rp.profile_key = 'W2' AND nc.category_key = 'EMPLOYMENT_OTHER_EXPENSE'
        THEN N'Unreimbursed employee expense'
    ELSE crm.report_line
END
FROM category_reporting_mappings crm
JOIN reporting_profiles rp ON rp.id = crm.reporting_profile_id
JOIN neutral_categories nc ON nc.id = crm.neutral_category_id
WHERE crm.report_line IS NULL;

IF EXISTS (
    SELECT 1
    FROM category_reporting_mappings crm
    JOIN reporting_profiles rp ON rp.id = crm.reporting_profile_id
    JOIN neutral_categories nc ON nc.id = crm.neutral_category_id
    WHERE rp.profile_key IN ('SCHEDULE_C', 'W2')
      AND nc.system = 1
      AND crm.report_line IS NULL
)
BEGIN
    THROW 50027, 'V26 postcheck failed: system Schedule C or W-2 category mapping is missing report_line', 1;
END;
