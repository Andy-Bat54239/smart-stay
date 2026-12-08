-- Add-on services sold with a stay. Shuttle (5 000) and buffet (10 000) come from Le Philo's flyers;
-- boat, quad and late checkout are placeholders to confirm with the client.
CREATE TABLE add_on (
	id      TEXT PRIMARY KEY,
	en      TEXT NOT NULL,
	fr      TEXT NOT NULL,
	price   BIGINT NOT NULL CHECK (price >= 0),
	per     TEXT NOT NULL CHECK (per IN ('STAY', 'PERSON', 'NIGHT')),
	active  BOOLEAN NOT NULL DEFAULT TRUE
);

INSERT INTO add_on (id, en, fr, price, per) VALUES
	('buffet', 'Buffet', 'Buffet', 10000, 'PERSON'),
	('shuttle', 'Shuttle (return)', 'Navette (aller/retour)', 5000, 'PERSON'),
	('boat', 'Estuary boat tour', 'Balade sur l''estuaire', 20000, 'PERSON'),
	('quad', 'Quad excursion', 'Excursion en quad', 15000, 'PERSON'),
	('late', 'Late checkout (16:00)', 'Départ tardif (16h)', 10000, 'STAY');
