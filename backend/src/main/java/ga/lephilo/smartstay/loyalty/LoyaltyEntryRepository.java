package ga.lephilo.smartstay.loyalty;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LoyaltyEntryRepository extends JpaRepository<LoyaltyEntry, UUID> {

	List<LoyaltyEntry> findByGuestIdOrderByAtDesc(UUID guestId);

	boolean existsByReservationIdAndKind(UUID reservationId, LoyaltyKind kind);
}
