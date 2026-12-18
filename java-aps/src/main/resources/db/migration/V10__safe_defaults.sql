-- Multi-machine splitting is opt-in until a site confirms batch flow rules.
-- V2 had not been released when this default was corrected.
UPDATE system_setting
SET setting_value = 'false'
WHERE setting_key = 'scheduler.allow_split';
