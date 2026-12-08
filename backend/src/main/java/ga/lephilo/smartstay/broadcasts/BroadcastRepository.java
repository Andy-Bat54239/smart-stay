package ga.lephilo.smartstay.broadcasts;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface BroadcastRepository extends JpaRepository<Broadcast, UUID> {

	List<Broadcast> findTop100ByOrderByCreatedAtDesc();

	@Query("select b.id from Broadcast b where b.status = ga.lephilo.smartstay.broadcasts.BroadcastStatus.SCHEDULED and b.scheduledAt <= :now")
	List<UUID> findDue(Instant now);

	/** Takes a scheduled broadcast for sending; 0 if it was already taken or cancelled. */
	@Modifying
	@Query("update Broadcast b set b.status = ga.lephilo.smartstay.broadcasts.BroadcastStatus.SENDING where b.id = :id and b.status = ga.lephilo.smartstay.broadcasts.BroadcastStatus.SCHEDULED")
	int claim(UUID id);
}
