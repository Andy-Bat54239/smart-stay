package ga.lephilo.smartstay.housekeeping;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface HousekeepingTaskRepository extends JpaRepository<HousekeepingTask, UUID> {

	Optional<HousekeepingTask> findFirstByRoomIdAndStageIn(UUID roomId, Collection<TaskStage> stages);

	List<HousekeepingTask> findByStageIn(Collection<TaskStage> stages);

	List<HousekeepingTask> findByStageAndDoneAtGreaterThanEqualOrderByDoneAt(TaskStage stage, Instant from);
}
