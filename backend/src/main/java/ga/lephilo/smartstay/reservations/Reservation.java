package ga.lephilo.smartstay.reservations;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import ga.lephilo.smartstay.rooms.RoomType;
import ga.lephilo.smartstay.pricing.Taxes;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

@Entity
@Table(name = "reservation")
public class Reservation {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false, unique = true, updatable = false)
	private String ref;
	@Column(nullable = false)
	private UUID guestId;
	private UUID roomId;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private RoomType roomType;
	@Column(nullable = false)
	private LocalDate checkIn;
	@Column(nullable = false)
	private LocalDate checkOut;
	private int adults;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ResStatus status;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private BookingChannel channel;
	private long nightlyRate;
	/** The tax rates in force when the booking was made, in basis points (see {@link Taxes}). */
	@Column(nullable = false, updatable = false)
	private int vatBp = Taxes.Rates.LEGACY.vatBp();
	@Column(nullable = false, updatable = false)
	private int serviceBp = Taxes.Rates.LEGACY.serviceBp();
	private String note;
	@Column(nullable = false, updatable = false)
	private Instant createdAt = Instant.now();
	@ElementCollection(fetch = FetchType.EAGER)
	@CollectionTable(name = "reservation_add_on", joinColumns = @JoinColumn(name = "reservation_id"))
	private List<BookedAddOn> addOns = new ArrayList<>();

	protected Reservation() {
	}

	public Reservation(String ref, UUID guestId, RoomType roomType, LocalDate checkIn, LocalDate checkOut, int adults,
			BookingChannel channel, long nightlyRate, String note) {
		this.ref = ref;
		this.guestId = guestId;
		this.roomType = roomType;
		this.checkIn = checkIn;
		this.checkOut = checkOut;
		this.adults = adults;
		this.channel = channel;
		this.nightlyRate = nightlyRate;
		this.note = note;
		this.status = ResStatus.PENDING;
	}

	public Taxes.Rates getTaxRates() {
		return new Taxes.Rates(vatBp, serviceBp);
	}

	/** Set once, when the booking is created. */
	public void setTaxRates(Taxes.Rates rates) {
		this.vatBp = rates.vatBp();
		this.serviceBp = rates.serviceBp();
	}

	public int nights() {
		return (int) ChronoUnit.DAYS.between(checkIn, checkOut);
	}

	/** True when the stay covers the night of {@code day}. */
	public boolean coversNight(LocalDate day) {
		return !day.isBefore(checkIn) && day.isBefore(checkOut);
	}

	public UUID getId() { return id; }
	public String getRef() { return ref; }
	public UUID getGuestId() { return guestId; }
	public UUID getRoomId() { return roomId; }
	public void setRoomId(UUID roomId) { this.roomId = roomId; }
	public RoomType getRoomType() { return roomType; }
	public void setRoomType(RoomType roomType) { this.roomType = roomType; }
	public LocalDate getCheckIn() { return checkIn; }
	public LocalDate getCheckOut() { return checkOut; }
	public int getAdults() { return adults; }
	public ResStatus getStatus() { return status; }
	public void setStatus(ResStatus status) { this.status = status; }
	public BookingChannel getChannel() { return channel; }
	public long getNightlyRate() { return nightlyRate; }
	public void setNightlyRate(long nightlyRate) { this.nightlyRate = nightlyRate; }
	public String getNote() { return note; }
	public Instant getCreatedAt() { return createdAt; }
	public List<BookedAddOn> getAddOns() { return addOns; }
}
