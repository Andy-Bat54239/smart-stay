package ga.lephilo.smartstay.messaging;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboundMessageRepository extends JpaRepository<OutboundMessage, UUID> {

	Optional<OutboundMessage> findFirstByRecipientOrderByAtDesc(String recipient);

	Optional<OutboundMessage> findFirstByStatusOrderByAtDesc(OutboundMessage.Status status);

	long countByStatusAndAtAfter(OutboundMessage.Status status, Instant since);

	@Query("""
			select m from OutboundMessage m
			where (:guestId is null or m.guestId = :guestId)
			order by m.at desc""")
	Page<OutboundMessage> search(UUID guestId, Pageable pageable);
}
