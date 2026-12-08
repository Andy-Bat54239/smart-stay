package ga.lephilo.smartstay.reservations;

import ga.lephilo.smartstay.pricing.AddOnPer;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

/** An add-on on a reservation, priced when it was booked. */
@Embeddable
public class BookedAddOn {

	@Column(name = "add_on_id", nullable = false)
	private String addOnId;
	@Column(nullable = false)
	private long unitPrice;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private AddOnPer per;

	protected BookedAddOn() {
	}

	public BookedAddOn(String addOnId, long unitPrice, AddOnPer per) {
		this.addOnId = addOnId;
		this.unitPrice = unitPrice;
		this.per = per;
	}

	public String getAddOnId() { return addOnId; }
	public long getUnitPrice() { return unitPrice; }
	public AddOnPer getPer() { return per; }
}
