package ga.lephilo.smartstay.messaging;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OutboundMessageRepository extends JpaRepository<OutboundMessage, UUID> {

	Optional<OutboundMessage> findFirstByRecipientOrderByAtDesc(String recipient);
}
