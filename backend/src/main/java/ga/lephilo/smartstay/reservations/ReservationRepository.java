package ga.lephilo.smartstay.reservations;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface ReservationRepository extends JpaRepository<Reservation, UUID>, JpaSpecificationExecutor<Reservation> {

	/** Live reservations overlapping the nights [from, to). */
	@Query("select r from Reservation r where r.status in :statuses and r.checkIn < :to and r.checkOut > :from")
	List<Reservation> findOverlapping(LocalDate from, LocalDate to, Collection<ResStatus> statuses);

	/** Live reservations holding this room on any night of [from, to), other than {@code exclude}. */
	@Query("""
			select r from Reservation r where r.roomId = :roomId and r.status in :statuses
			and r.checkIn < :to and r.checkOut > :from and r.id <> :exclude""")
	List<Reservation> findRoomConflicts(UUID roomId, LocalDate from, LocalDate to, Collection<ResStatus> statuses, UUID exclude);

	@Query(value = "select nextval('reservation_ref_seq')", nativeQuery = true)
	long nextRef();

	@Query("select r from Reservation r where r.checkIn = :day and r.status in :statuses")
	List<Reservation> findArrivals(LocalDate day, Collection<ResStatus> statuses);

	@Query("select r from Reservation r where r.checkOut = :day and r.status in :statuses")
	List<Reservation> findDepartures(LocalDate day, Collection<ResStatus> statuses);

	/** Bookings arriving on a day of [from, to] (the automated reminders). */
	@Query("select r.id from Reservation r where r.checkIn between :from and :to and r.status in :statuses")
	List<UUID> idsArriving(LocalDate from, LocalDate to, Collection<ResStatus> statuses);

	/** Bookings leaving on a day of [from, to]. */
	@Query("select r.id from Reservation r where r.checkOut between :from and :to and r.status in :statuses")
	List<UUID> idsLeaving(LocalDate from, LocalDate to, Collection<ResStatus> statuses);

	/** Bookings arriving after {@code day} that were made before {@code madeBefore}. */
	@Query("select r.id from Reservation r where r.checkIn > :day and r.createdAt <= :madeBefore and r.status in :statuses")
	List<UUID> idsArrivingAfter(LocalDate day, Instant madeBefore, Collection<ResStatus> statuses);
}
