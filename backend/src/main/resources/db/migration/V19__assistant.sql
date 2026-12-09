-- Philo, the virtual assistant: conversations, their messages, booking/cancellation proposals the guest
-- confirms, the FAQ the assistant answers from, and the questions it couldn't answer.

CREATE TABLE assistant_conversation (
	id                UUID PRIMARY KEY,
	user_id           UUID REFERENCES app_user (id) ON DELETE CASCADE,  -- a signed-in guest or staff member
	visitor_key_hash  TEXT,                                             -- SHA-256 of a visitor's secret key
	guest_id          UUID REFERENCES guest (id) ON DELETE SET NULL,
	audience          TEXT NOT NULL CHECK (audience IN ('VISITOR', 'GUEST', 'STAFF')),
	lang              TEXT NOT NULL CHECK (lang IN ('EN', 'FR')),
	status            TEXT NOT NULL DEFAULT 'AI' CHECK (status IN ('AI', 'WAITING', 'STAFF', 'CLOSED')),
	topic             TEXT,
	assigned_to       UUID REFERENCES app_user (id) ON DELETE SET NULL,
	escalation_reason TEXT,
	escalated_at      TIMESTAMPTZ,
	created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
	updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
	CHECK ((user_id IS NULL) <> (visitor_key_hash IS NULL))
);
CREATE INDEX assistant_conversation_inbox ON assistant_conversation (updated_at DESC) WHERE audience <> 'STAFF';
CREATE INDEX assistant_conversation_user ON assistant_conversation (user_id, updated_at DESC);

CREATE TABLE assistant_message (
	id                 UUID PRIMARY KEY,
	seq                BIGINT GENERATED ALWAYS AS IDENTITY,
	conversation_id    UUID NOT NULL REFERENCES assistant_conversation (id) ON DELETE CASCADE,
	author             TEXT NOT NULL CHECK (author IN ('PERSON', 'AI', 'STAFF', 'EVENT')),
	text               TEXT NOT NULL,
	claude             JSONB,                       -- AI: the Claude messages of the turn (history for later turns)
	cards              JSONB NOT NULL DEFAULT '[]', -- proposals and buttons shown under an AI reply
	tools              JSONB NOT NULL DEFAULT '[]',     -- the tools it used
	staff_id           UUID REFERENCES app_user (id) ON DELETE SET NULL,
	staff_name         TEXT,
	rating             SMALLINT CHECK (rating IN (-1, 1)),
	model              TEXT,
	input_tokens       INT,
	output_tokens      INT,
	cache_read_tokens  INT,
	cache_write_tokens INT,
	at                 TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX assistant_message_conversation ON assistant_message (conversation_id, seq);
CREATE INDEX assistant_message_ai_at ON assistant_message (at) WHERE author = 'AI';

CREATE TABLE assistant_proposal (
	id              UUID PRIMARY KEY,
	conversation_id UUID NOT NULL REFERENCES assistant_conversation (id) ON DELETE CASCADE,
	user_id         UUID NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
	kind            TEXT NOT NULL CHECK (kind IN ('BOOKING', 'CANCELLATION')),
	payload         JSONB NOT NULL,
	status          TEXT NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'DONE')),
	reservation_id  UUID REFERENCES reservation (id) ON DELETE SET NULL,
	ref             TEXT,
	created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
	expires_at      TIMESTAMPTZ NOT NULL,
	done_at         TIMESTAMPTZ
);

CREATE TABLE assistant_faq (
	id          UUID PRIMARY KEY,
	question_en TEXT NOT NULL,
	answer_en   TEXT NOT NULL,
	question_fr TEXT NOT NULL,
	answer_fr   TEXT NOT NULL,
	sort        INT NOT NULL DEFAULT 0,
	updated_by  TEXT,
	updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE assistant_unanswered (
	id              UUID PRIMARY KEY,
	conversation_id UUID REFERENCES assistant_conversation (id) ON DELETE SET NULL,
	question        TEXT NOT NULL,
	lang            TEXT NOT NULL CHECK (lang IN ('EN', 'FR')),
	at              TIMESTAMPTZ NOT NULL DEFAULT now(),
	resolved_at     TIMESTAMPTZ,
	resolved_by     TEXT
);
CREATE INDEX assistant_unanswered_open ON assistant_unanswered (at DESC) WHERE resolved_at IS NULL;

-- From the prototype's FAQ and the hotel's site: to confirm with the client (times, policies, package prices).
INSERT INTO assistant_faq (id, sort, question_en, answer_en, question_fr, answer_fr) VALUES
	(gen_random_uuid(), 1, 'Check-in and check-out times?',
	 'Check-in from 14:00, check-out by 12:00. Late check-out until 16:00 costs 10 000 FCFA.',
	 'Horaires d''arrivée et de départ ?',
	 'Arrivée dès 14h, départ avant 12h. Le départ tardif jusqu''à 16h coûte 10 000 FCFA.'),
	(gen_random_uuid(), 2, 'Where is the hotel and how do I get there?',
	 'Auberge Le Philo is in Ozouri, about 37 km from Port-Gentil. Our shuttle leaves from in front of CECADO Matanda (5 000 FCFA per person, return); call +241 074 10 60 80 to reserve a seat.',
	 'Où se trouve l''auberge et comment y venir ?',
	 'L''Auberge Le Philo se trouve à Ozouri, à environ 37 km de Port-Gentil. Notre navette part devant le CECADO Matanda (5 000 FCFA par personne, aller-retour) ; réservez au +241 074 10 60 80.'),
	(gen_random_uuid(), 3, 'How can I pay?',
	 'Airtel Money, Moov Money, Visa/Mastercard, cash at the front desk, or bank transfer. A 30% deposit confirms a booking.',
	 'Comment payer ?',
	 'Airtel Money, Moov Money, Visa/Mastercard, espèces à la réception ou virement bancaire. Un acompte de 30 % confirme la réservation.'),
	(gen_random_uuid(), 4, 'Cancellation policy?',
	 'Free cancellation up to 48 hours before arrival; after that the deposit is kept.',
	 'Politique d''annulation ?',
	 'Annulation gratuite jusqu''à 48 heures avant l''arrivée ; ensuite l''acompte est conservé.'),
	(gen_random_uuid(), 5, 'What are the 2-night packages?',
	 'Solo Stay 99 990 FCFA, Duo Stay 139 990 FCFA, VIP Stay 159 990 FCFA, for 2 nights, with the restaurant (breakfast included), return transport and free billiards and baby-foot.',
	 'Quels sont les forfaits 2 nuits ?',
	 'Séjour Solo 99 990 FCFA, Séjour Duo 139 990 FCFA, Séjour VIP 159 990 FCFA, pour 2 nuits, avec la restauration (petit-déjeuner inclus), le transport aller-retour et le billard et baby-foot gratuits.'),
	(gen_random_uuid(), 6, 'What activities are there?',
	 'Quad excursions, boat trips on the estuary, billiards and baby-foot, open-air grills, buffets and live concerts at weekends.',
	 'Quelles activités ?',
	 'Excursions en quad, balades en bateau sur l''estuaire, billard et baby-foot, grillades, buffets et concerts live le week-end.');
