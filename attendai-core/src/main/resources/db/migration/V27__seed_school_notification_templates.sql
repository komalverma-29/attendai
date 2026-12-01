-- V27: Seed school-domain notification templates
-- These templates are used by the attendai-school module for student absence
-- notifications. Using INSERT IGNORE so the migration is re-runnable safely.

INSERT IGNORE INTO notification_templates
    (type_code, channel, locale, subject, body_template, is_active, is_deleted)
VALUES
-- -------------------------------------------------------------------------
-- SCHOOL_STUDENT_ABSENT
-- Sent by DailyAttendanceServiceImpl.runMarkAbsentJob() when a student is
-- marked absent for the day.
-- Variables: {{date}} (ISO date string, e.g. "2025-10-08")
-- -------------------------------------------------------------------------
('SCHOOL_STUDENT_ABSENT', 'EMAIL', 'en',
 'Student Absence Notification - {{date}}',
 'This is to inform you that your ward was marked absent on {{date}}. Please contact the school if you have any questions.',
 TRUE, FALSE),

('SCHOOL_STUDENT_ABSENT', 'IN_APP', 'en',
 'Absence Recorded - {{date}}',
 'Your ward was marked absent on {{date}}.',
 TRUE, FALSE);
