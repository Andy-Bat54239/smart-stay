-- Paged history lists (reservations, guests, payments) and the store's working set.

-- Each booking's folio totals in SQL, with the same maths as billing/FolioService.summaries: room nights at the
-- booked rate, add-ons by their counting rule, extra charges (discounts negative) make the subtotal; each tax line
-- is round(subtotal × rate) (Java Math.round: half up); payments (refunds negative) are taken off.
-- FolioBalanceViewTest checks it against FolioService.
CREATE VIEW folio_balance AS
SELECT r.id AS reservation_id,
       s.subtotal,
       s.subtotal + t.tax AS total,
       p.paid,
       s.subtotal + t.tax - p.paid AS balance
FROM reservation r
CROSS JOIN LATERAL (
	SELECT (r.nightly_rate * (r.check_out - r.check_in)
	       + COALESCE((SELECT sum(a.unit_price * CASE a.per WHEN 'STAY' THEN 1 WHEN 'PERSON' THEN r.adults ELSE r.check_out - r.check_in END)
	                   FROM reservation_add_on a WHERE a.reservation_id = r.id), 0)
	       + COALESCE((SELECT sum(c.amount) FROM charge c WHERE c.reservation_id = r.id), 0))::bigint AS subtotal
) s
CROSS JOIN LATERAL (
	SELECT (floor(s.subtotal * r.vat_bp / 10000.0 + 0.5) + floor(s.subtotal * r.service_bp / 10000.0 + 0.5))::bigint AS tax
) t
CROSS JOIN LATERAL (
	SELECT COALESCE(sum(pay.amount), 0)::bigint AS paid FROM payment pay WHERE pay.reservation_id = r.id
) p;

CREATE INDEX reservation_check_out_ix ON reservation (check_out);
CREATE INDEX reservation_status_ix ON reservation (status);
CREATE INDEX reservation_check_in_desc_ix ON reservation (check_in DESC, ref DESC);
