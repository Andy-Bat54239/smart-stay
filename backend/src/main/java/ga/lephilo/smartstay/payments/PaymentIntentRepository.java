package ga.lephilo.smartstay.payments;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface PaymentIntentRepository extends JpaRepository<PaymentIntent, UUID> {

	/** Locks the row so a poll, a callback and the sweep can't settle the same request twice. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from PaymentIntent i where i.id = ?1")
	Optional<PaymentIntent> lockById(UUID id);

	Optional<PaymentIntent> findByProviderAndProviderRef(String provider, String providerRef);

	Optional<PaymentIntent> findByCreatedByAndIdempotencyKey(UUID createdBy, String idempotencyKey);

	boolean existsByReservationIdAndStatus(UUID reservationId, IntentStatus status);

	@Query("select i.id from PaymentIntent i where i.status = ga.lephilo.smartstay.payments.IntentStatus.PENDING")
	List<UUID> findPendingIds();
}
