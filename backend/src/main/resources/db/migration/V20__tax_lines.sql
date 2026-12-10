-- Tax lines the hotel charges on a folio (VAT, service charge), in basis points (1000 = 10 %). Editable by
-- finance, managers and admins. Each booking keeps the rates in force when it was made, so a change never
-- rewrites an existing invoice. Rates are demo values to confirm with the client (10 % from the prototype).
CREATE TABLE tax_line (
	code        TEXT PRIMARY KEY CHECK (code IN ('VAT', 'SERVICE')),
	sort        INT NOT NULL,
	en          TEXT NOT NULL,
	fr          TEXT NOT NULL,
	bp          INT NOT NULL CHECK (bp BETWEEN 0 AND 3000),
	active      BOOLEAN NOT NULL,
	updated_by  TEXT,
	updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO tax_line (code, sort, en, fr, bp, active) VALUES
	('VAT', 1, 'VAT', 'TVA', 1000, TRUE),
	('SERVICE', 2, 'Service charge', 'Frais de service', 500, FALSE);

-- The rates a booking was made with (0 = the line was off). Existing bookings had the fixed 10 % VAT.
ALTER TABLE reservation
	ADD COLUMN vat_bp INT NOT NULL DEFAULT 1000 CHECK (vat_bp BETWEEN 0 AND 3000),
	ADD COLUMN service_bp INT NOT NULL DEFAULT 0 CHECK (service_bp BETWEEN 0 AND 3000);
