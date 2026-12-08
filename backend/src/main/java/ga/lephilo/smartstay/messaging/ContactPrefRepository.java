package ga.lephilo.smartstay.messaging;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ContactPrefRepository extends JpaRepository<ContactPref, ContactPref.Key> {

	List<ContactPref> findByGuestId(UUID guestId);
}
