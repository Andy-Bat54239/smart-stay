package ga.lephilo.smartstay.housekeeping;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StockMovementRepository extends JpaRepository<StockMovement, UUID> {

	List<StockMovement> findByReasonAndAtGreaterThanEqual(MoveReason reason, Instant from);

	/** When each item's use was first recorded (null if never). */
	Optional<StockMovement> findFirstByItemIdAndReasonOrderByAtAsc(UUID itemId, MoveReason reason);
}
