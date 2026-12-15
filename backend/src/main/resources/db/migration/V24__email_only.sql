-- Email is the only way messages leave the system: SMS and WhatsApp, and the choice between channels, are gone.

-- Preferences: one answer per kind of message. Someone who accepted booking messages or reminders on any channel
-- still gets them, by email; for promotions only the answer given for email counts.
CREATE TEMP TABLE pref_by_email ON COMMIT DROP AS
SELECT guest_id, category, bool_or(enabled) AS enabled
  FROM contact_pref
 WHERE category <> 'PROMOS' OR channel = 'EMAIL'
 GROUP BY guest_id, category;
DELETE FROM contact_pref;
ALTER TABLE contact_pref DROP CONSTRAINT contact_pref_pkey;
ALTER TABLE contact_pref DROP COLUMN channel;
ALTER TABLE contact_pref ADD PRIMARY KEY (guest_id, category);
INSERT INTO contact_pref (guest_id, category, enabled) SELECT guest_id, category, enabled FROM pref_by_email;

ALTER TABLE auto_rule DROP COLUMN channels;

-- sent false: the rule had its turn, but the guest refuses these messages or has no email address.
ALTER TABLE auto_send ADD COLUMN sent BOOLEAN NOT NULL DEFAULT false;
UPDATE auto_send SET sent = true WHERE channel IS NOT NULL;
ALTER TABLE auto_send DROP COLUMN channel;

ALTER TABLE broadcast DROP COLUMN channels;
ALTER TABLE otp_challenge DROP COLUMN channel;
-- Messages sent by SMS before this stay in the history, with the phone number as recipient.
ALTER TABLE outbound_message DROP COLUMN channel;
