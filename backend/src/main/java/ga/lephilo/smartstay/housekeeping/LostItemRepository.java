package ga.lephilo.smartstay.housekeeping;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LostItemRepository extends JpaRepository<LostItem, UUID> {

	List<LostItem> findAllByOrderByFoundAtDesc();
}
