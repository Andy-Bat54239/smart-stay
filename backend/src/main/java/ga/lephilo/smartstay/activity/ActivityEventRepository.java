package ga.lephilo.smartstay.activity;

import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ActivityEventRepository extends JpaRepository<ActivityEvent, UUID> {

	Slice<ActivityEvent> findAllByOrderByAtDesc(Pageable page);
}
