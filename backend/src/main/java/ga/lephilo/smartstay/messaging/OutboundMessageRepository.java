package ga.lephilo.smartstay.messaging;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboundMessageRepository extends JpaRepository<OutboundMessage, UUID> {

	Optional<OutboundMessage> findFirstByRecipientOrderByAtDesc(String recipient);

	Optional<OutboundMessage> findFirstByChannelAndStatusOrderByAtDesc(Channel channel, OutboundMessage.Status status);

	/** Rows of [channel, status, count]. */
	@Query("select m.channel, m.status, count(m) from OutboundMessage m where m.at > :since group by m.channel, m.status")
	List<Object[]> countSince(Instant since);

	@Query("""
			select m from OutboundMessage m
			where (:guestId is null or m.guestId = :guestId) and (:channel is null or m.channel = :channel)
			order by m.at desc""")
	Page<OutboundMessage> search(UUID guestId, Channel channel, Pageable pageable);
}
