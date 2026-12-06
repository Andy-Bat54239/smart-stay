-- Billing (frontend Charge and Payment in seed2.ts). A folio is the stay (room + add-ons) plus these
-- charges, with tax on top, minus these payments. Amounts are whole FCFA.

-- Promo codes (were PROMOS in frontend BillingPage.tsx). Percentages are placeholders to confirm with the client.
CREATE TABLE promo_code (
	code        TEXT PRIMARY KEY CHECK (code = upper(code)),
	pct         INT NOT NULL CHECK (pct BETWEEN 1 AND 50),
	en          TEXT NOT NULL,
	fr          TEXT NOT NULL,
	active      BOOLEAN NOT NULL DEFAULT TRUE,
	created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO promo_code (code, pct, en, fr) VALUES
	('PHILO10', 10, 'Promo PHILO10', 'Promo PHILO10'),
	('FIDELE15', 15, 'Loyalty 15%', 'Fidélité 15 %'),
	('TOMBOLA', 5, 'Tombola winner 5%', 'Gagnant tombola 5 %');

-- Extra charges on a folio; discounts are negative charges.
CREATE TABLE charge (
	id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	reservation_id  UUID NOT NULL REFERENCES reservation (id),
	at              TIMESTAMPTZ NOT NULL DEFAULT now(),
	en              TEXT NOT NULL,
	fr              TEXT NOT NULL,
	amount          BIGINT NOT NULL CHECK (amount <> 0),   -- before tax
	kind            TEXT NOT NULL CHECK (kind IN ('SERVICE', 'FNB', 'DAMAGE', 'DISCOUNT')),
	promo_code      TEXT REFERENCES promo_code (code),
	created_by      UUID REFERENCES app_user (id),
	CONSTRAINT charge_sign CHECK ((kind = 'DISCOUNT') = (amount < 0))
);

CREATE INDEX charge_reservation_ix ON charge (reservation_id);

-- Mobile-money attempts (Airtel Money, Moov Money) through a pluggable gateway. A succeeded intent
-- becomes exactly one payment.
CREATE TABLE payment_intent (
	id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	reservation_id   UUID NOT NULL REFERENCES reservation (id),
	method           TEXT NOT NULL CHECK (method IN ('AIRTEL', 'MOOV')),
	provider         TEXT NOT NULL,                 -- gateway that handled it (sandbox, ...)
	provider_ref     TEXT,                          -- the gateway's transaction id
	phone            TEXT NOT NULL,
	amount           BIGINT NOT NULL CHECK (amount > 0),
	kind             TEXT NOT NULL CHECK (kind IN ('DEPOSIT', 'PAYMENT')),
	status           TEXT NOT NULL CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'EXPIRED')),
	failure_reason   TEXT,
	idempotency_key  TEXT NOT NULL,
	created_by       UUID REFERENCES app_user (id),
	created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
	expires_at       TIMESTAMPTZ NOT NULL,
	settled_at       TIMESTAMPTZ,
	CONSTRAINT payment_intent_idem_ux UNIQUE (created_by, idempotency_key),
	CONSTRAINT payment_intent_provider_ux UNIQUE (provider, provider_ref)
);

CREATE INDEX payment_intent_pending_ix ON payment_intent (status) WHERE status = 'PENDING';

CREATE SEQUENCE payment_ref_seq START 70412;

-- Money in (deposits, payments) and out (refunds, negative).
CREATE TABLE payment (
	id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
	reservation_id  UUID NOT NULL REFERENCES reservation (id),
	at              TIMESTAMPTZ NOT NULL DEFAULT now(),
	method          TEXT NOT NULL CHECK (method IN ('AIRTEL', 'MOOV', 'CARD', 'CASH', 'BANK')),
	amount          BIGINT NOT NULL CHECK (amount <> 0),
	ref             TEXT NOT NULL UNIQUE,
	kind            TEXT NOT NULL CHECK (kind IN ('DEPOSIT', 'PAYMENT', 'REFUND')),
	payer           TEXT,
	note            TEXT,
	intent_id       UUID UNIQUE REFERENCES payment_intent (id),   -- exactly one payment per mobile-money intent
	recorded_by     UUID REFERENCES app_user (id),
	CONSTRAINT payment_sign CHECK ((kind = 'REFUND') = (amount < 0))
);

CREATE INDEX payment_reservation_ix ON payment (reservation_id);
CREATE INDEX payment_at_ix ON payment (at);
