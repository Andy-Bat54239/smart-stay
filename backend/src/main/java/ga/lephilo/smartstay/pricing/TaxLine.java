package ga.lephilo.smartstay.pricing;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A tax charged on folios (VAT, service charge), in basis points: 1000 = 10 %. */
@Entity
@Table(name = "tax_line")
public class TaxLine {

	public static final String VAT = "VAT";
	public static final String SERVICE = "SERVICE";

	@Id
	private String code;
	private int sort;
	@Column(nullable = false)
	private String en;
	@Column(nullable = false)
	private String fr;
	private int bp;
	private boolean active;
	private String updatedBy;
	@Column(nullable = false)
	private Instant updatedAt = Instant.now();

	protected TaxLine() {
	}

	public String getCode() { return code; }
	public int getSort() { return sort; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
	public int getBp() { return bp; }
	public boolean isActive() { return active; }
	public String getUpdatedBy() { return updatedBy; }
	public Instant getUpdatedAt() { return updatedAt; }

	public void update(int bp, boolean active, String by) {
		this.bp = bp;
		this.active = active;
		this.updatedBy = by;
		this.updatedAt = Instant.now();
	}
}
