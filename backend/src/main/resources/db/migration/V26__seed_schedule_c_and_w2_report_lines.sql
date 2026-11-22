UPDATE category_reporting_mappings crm
SET report_line = (
    SELECT CASE
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SERVICE_INCOME'
            THEN 'Part I, Line 1'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'ADVERTISING'
            THEN 'Line 8'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SCHEDULE_C_CAR_AND_TRUCK'
            THEN 'Line 9'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SCHEDULE_C_CONTRACT_LABOR'
            THEN 'Line 11'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'INSURANCE'
            THEN 'Line 15'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'LEGAL_AND_PROFESSIONAL'
            THEN 'Line 17'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SCHEDULE_C_OFFICE_EXPENSE'
            THEN 'Line 18'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'REPAIRS_AND_MAINTENANCE'
            THEN 'Line 21'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'SUPPLIES'
            THEN 'Line 22'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'UTILITIES'
            THEN 'Line 25'
        WHEN rp.profile_key = 'SCHEDULE_C' AND nc.category_key = 'OTHER_EXPENSE'
            THEN 'Line 27a'
        WHEN rp.profile_key = 'W2' AND nc.category_key = 'WAGES'
            THEN 'Form W-2, Box 1'
        WHEN rp.profile_key = 'W2' AND nc.category_key = 'REIMBURSEMENT'
            THEN 'Accountable plan reimbursement'
        WHEN rp.profile_key = 'W2' AND nc.category_key = 'EMPLOYMENT_OTHER_EXPENSE'
            THEN 'Unreimbursed employee expense'
        ELSE crm.report_line
    END
    FROM reporting_profiles rp, neutral_categories nc
    WHERE rp.id = crm.reporting_profile_id
      AND nc.id = crm.neutral_category_id
)
WHERE crm.report_line IS NULL;

SELECT 1 / CASE WHEN COUNT(*) = 0 THEN 1 ELSE 0 END
FROM category_reporting_mappings crm
JOIN reporting_profiles rp ON rp.id = crm.reporting_profile_id
JOIN neutral_categories nc ON nc.id = crm.neutral_category_id
WHERE rp.profile_key IN ('SCHEDULE_C', 'W2')
  AND nc.system = TRUE
  AND crm.report_line IS NULL;
