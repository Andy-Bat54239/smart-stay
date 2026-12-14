package ga.lephilo.smartstay.billing;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ChargeRepository extends JpaRepository<Charge, UUID> {

	List<Charge> findByReservationIdInOrderByAt(Collection<UUID> reservationIds);

	List<Charge> findByReservationIdOrderByAt(UUID reservationId);

	/** Rows of [reservationId, sum of amounts]. */
	@Query("select c.reservationId, sum(c.amount) from Charge c where c.reservationId in ?1 group by c.reservationId")
	List<Object[]> sumByReservation(Collection<UUID> reservationIds);
}
