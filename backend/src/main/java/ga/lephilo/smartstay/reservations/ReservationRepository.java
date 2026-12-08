package ga.lephilo.smartstay.reservations;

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
}
