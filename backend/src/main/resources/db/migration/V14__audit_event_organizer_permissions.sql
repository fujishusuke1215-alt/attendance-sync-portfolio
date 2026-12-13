ALTER TABLE permission_audit DROP CONSTRAINT permission_audit_action_check;

ALTER TABLE permission_audit ADD CONSTRAINT permission_audit_action_check CHECK (action IN (
    'permissions_read', 'audit_read', 'administrator_grant', 'administrator_revoke',
    'view_grant', 'view_revoke', 'recovery_grant', 'event_organizer_grant', 'event_organizer_revoke'
));
