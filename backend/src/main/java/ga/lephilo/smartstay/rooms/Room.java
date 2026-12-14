package ga.lephilo.smartstay.rooms;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "room")
public class Room {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false, unique = true)
	private String number;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private RoomType type;
	private int floor;
	private long price;
	private int capacity;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private RoomStatus status = RoomStatus.AVAILABLE;
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(nullable = false)
	private List<String> amenities = new ArrayList<>();
	private String viewEn;
	private String viewFr;
	/** Why the room is out of order; cleared when it leaves maintenance. */
	private String maintenanceNote;

	protected Room() {
	}

	public Room(String number, RoomType type, int floor, long price, int capacity, List<String> amenities, String viewEn, String viewFr) {
		this.number = number;
		this.type = type;
		this.floor = floor;
		this.price = price;
		this.capacity = capacity;
		this.amenities = new ArrayList<>(amenities);
		this.viewEn = viewEn;
		this.viewFr = viewFr;
	}

	/** Rooms in maintenance can't be booked or assigned. */
	public boolean isBookable() {
		return status != RoomStatus.MAINTENANCE;
	}

	public UUID getId() { return id; }
	public String getNumber() { return number; }
	public RoomType getType() { return type; }
	public int getFloor() { return floor; }
	public long getPrice() { return price; }
	public void setPrice(long price) { this.price = price; }
	public int getCapacity() { return capacity; }
	public RoomStatus getStatus() { return status; }
	public void setStatus(RoomStatus status) { this.status = status; }
	public List<String> getAmenities() { return amenities; }
	public String getViewEn() { return viewEn; }
	public String getViewFr() { return viewFr; }
	public String getMaintenanceNote() { return maintenanceNote; }
	public void setMaintenanceNote(String maintenanceNote) { this.maintenanceNote = maintenanceNote; }
}
