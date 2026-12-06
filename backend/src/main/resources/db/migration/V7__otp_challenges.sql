-- One-time codes: staff sign-in (MFA), guest sign-up verification, staff invitations.
CREATE TABLE otp_challenge (
	id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	user_id      UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
	purpose      TEXT NOT NULL CHECK (purpose IN ('LOGIN_MFA', 'REGISTER', 'INVITE')),
	channel      TEXT NOT NULL CHECK (channel IN ('SMS', 'EMAIL')),
	code_hash    TEXT NOT NULL,
	attempts     INT NOT NULL DEFAULT 0,
	created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
	expires_at   TIMESTAMPTZ NOT NULL,
	consumed_at  TIMESTAMPTZ
);

CREATE INDEX otp_challenge_user_ix ON otp_challenge (user_id, purpose, created_at DESC);
