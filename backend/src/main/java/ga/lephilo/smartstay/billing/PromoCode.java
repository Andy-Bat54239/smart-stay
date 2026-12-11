package ga.lephilo.smartstay.billing;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "promo_code")
public class PromoCode {

	@Id
	private String code;
	private int pct;
	@Column(nullable = false)
	private String en;
	@Column(nullable = false)
	private String fr;
	private boolean active;
	@Column(nullable = false, updatable = false)
	private Instant createdAt = Instant.now();

	protected PromoCode() {
	}

	public PromoCode(String code, int pct, String en, String fr) {
		this.code = code;
		this.pct = pct;
		this.en = en;
		this.fr = fr;
		this.active = true;
	}

	public void update(int pct, String en, String fr, boolean active) {
		this.pct = pct;
		this.en = en;
		this.fr = fr;
		this.active = active;
	}

	public String getCode() { return code; }
	public int getPct() { return pct; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
	public boolean isActive() { return active; }
}
