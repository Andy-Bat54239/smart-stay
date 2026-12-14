package ga.lephilo.smartstay.housekeeping;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Linen or a supply, with its target ("par") level. The quantity only changes through movements. */
@Entity
@Table(name = "stock_item")
public class StockItem {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private String en;
	@Column(nullable = false)
	private String fr;
	@Column(nullable = false)
	private String unit;
	private int qty;
	private int par;
	/** Expected daily use, until enough use has been recorded to average it. */
	@Column(nullable = false)
	private BigDecimal usePerDay;
	private int position;

	protected StockItem() {
	}

	public StockItem(String en, String fr, String unit, int qty, int par, BigDecimal usePerDay, int position) {
		this.en = en;
		this.fr = fr;
		this.unit = unit;
		this.qty = qty;
		this.par = par;
		this.usePerDay = usePerDay;
		this.position = position;
	}

	public UUID getId() { return id; }
	public String getEn() { return en; }
	public String getFr() { return fr; }
	public String getUnit() { return unit; }
	public int getQty() { return qty; }
	public void setQty(int qty) { this.qty = qty; }
	public int getPar() { return par; }
	public BigDecimal getUsePerDay() { return usePerDay; }
	public int getPosition() { return position; }
}
