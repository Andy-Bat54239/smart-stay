package ga.lephilo.smartstay.pricing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "add_on")
public class AddOn {

	@Id
	private String id;
	@Column(nullable = false)
	private String en;
	@Column(nullable = false)
	private String fr;
	private long price;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private AddOnPer per;
	private boolean active;

	protected AddOn() {
	}

	public String getId() { return id; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
	public long getPrice() { return price; }
	public AddOnPer getPer() { return per; }
	public boolean isActive() { return active; }
}
