package ga.lephilo.smartstay.billing;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface PaymentRepository extends JpaRepository<Payment, UUID>, JpaSpecificationExecutor<Payment> {

	List<Payment> findByReservationIdOrderByAt(UUID reservationId);

	boolean existsByIntentId(UUID intentId);

	/** Rows of [reservationId, sum of amounts]. */
	@Query("select p.reservationId, sum(p.amount) from Payment p where p.reservationId in ?1 group by p.reservationId")
	List<Object[]> sumByReservation(Collection<UUID> reservationIds);

	@Query(value = "select nextval('payment_ref_seq')", nativeQuery = true)
	long nextRef();
}
