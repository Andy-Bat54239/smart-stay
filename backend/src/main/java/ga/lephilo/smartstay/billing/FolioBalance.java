package ga.lephilo.smartstay.billing;

import java.util.UUID;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A booking's folio totals, read from the {@code folio_balance} view (V23): the same maths as
 * {@link FolioService#summaries}, usable in queries (working set, guest spend, sorting).
 */
@Entity
@Immutable
@Table(name = "folio_balance")
public class FolioBalance {

	@Id
	@Column(name = "reservation_id")
	private UUID reservationId;

	private long subtotal;
	private long total;
	private long paid;
	private long balance;

	protected FolioBalance() {
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public long getSubtotal() {
		return subtotal;
	}

	public long getTotal() {
		return total;
	}

	public long getPaid() {
		return paid;
	}

	public long getBalance() {
		return balance;
	}
}
