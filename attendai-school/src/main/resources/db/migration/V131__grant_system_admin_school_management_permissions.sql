-- V131: Grant SYSTEM_ADMIN the school-management permissions needed for initial setup.
--
-- Rationale:
--   The SYSTEM_ADMIN role holds all CORE_* permissions (V10) and is the bootstrap
--   administrator account for a fresh installation. Without school-management permissions,
--   the bootstrap admin cannot create the first school record or register an administrator
--   for it, creating a chicken-and-egg deadlock.
--
--   We grant ONLY the SCHOOL_SCHOOL_* and SCHOOL_ADMINISTRATOR_* permissions because:
--     - SCHOOL_SCHOOL_*        — allows creating and managing school entities (platform-level)
--     - SCHOOL_ADMINISTRATOR_* — allows creating the first school administrator
--
--   We deliberately do NOT grant all SCHOOL_* permissions to SYSTEM_ADMIN because
--   day-to-day school operations (timetable, attendance, leave, students, teachers, etc.)
--   belong to SCHOOL_ADMIN users, not the platform system administrator.
--
-- This is the smallest consistent change that unblocks a fresh installation.
INSERT IGNORE INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id
FROM roles r
CROSS JOIN permissions p
WHERE r.code = 'SYSTEM_ADMIN'
  AND p.code IN (
      'SCHOOL_SCHOOL_CREATE',
      'SCHOOL_SCHOOL_READ',
      'SCHOOL_SCHOOL_UPDATE',
      'SCHOOL_SCHOOL_DELETE',
      'SCHOOL_ADMINISTRATOR_CREATE',
      'SCHOOL_ADMINISTRATOR_READ',
      'SCHOOL_ADMINISTRATOR_UPDATE',
      'SCHOOL_ADMINISTRATOR_DELETE'
  )
  AND p.is_deleted = FALSE;
