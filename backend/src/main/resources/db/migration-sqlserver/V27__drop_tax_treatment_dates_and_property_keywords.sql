-- An activity's tax treatment is now only what financial_activities says, for every year. Stop if
-- the current dated assignment disagrees, because reports would then change without anyone asking.
IF EXISTS (
    SELECT 1
    FROM activity_reporting_profile_assignments assignment
    JOIN financial_activities activity ON activity.id = assignment.activity_id
    JOIN reporting_profiles profile ON profile.id = assignment.reporting_profile_id
    WHERE assignment.effective_to IS NULL
      AND profile.profile_key <> activity.tax_treatment
)
BEGIN
    THROW 50030, 'V27 precheck failed: an activity tax treatment differs from its current reporting profile', 1;
END;
GO

DROP TABLE activity_reporting_profile_assignments;

-- These keywords duplicate email_keyword_classification_history through the property's activity. Rows
-- without a counterpart are not copied: they have no category, and they include keywords the user
-- deleted on Activities.
DROP TABLE email_keyword_property_history;

-- Written since V14 but never read; origin holds the same value.
ALTER TABLE inbox_items DROP COLUMN legacy_source_type;
GO
