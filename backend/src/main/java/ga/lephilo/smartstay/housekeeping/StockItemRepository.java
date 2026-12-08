package ga.lephilo.smartstay.housekeeping;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface StockItemRepository extends JpaRepository<StockItem, UUID> {

	List<StockItem> findAllByOrderByPositionAscEnAsc();
}
