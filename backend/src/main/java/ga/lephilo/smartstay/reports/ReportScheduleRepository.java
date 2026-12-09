package ga.lephilo.smartstay.reports;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ReportScheduleRepository extends JpaRepository<ReportSchedule, UUID> {

	List<ReportSchedule> findAllByOrderByCreatedAt();

	@Query("select s from ReportSchedule s where s.active = true and s.nextRunAt <= :now")
	List<ReportSchedule> findDue(Instant now);

	/** Moves a due schedule to its next run; 0 if another pass already took this run. */
	@Modifying
	@Query("update ReportSchedule s set s.nextRunAt = :next where s.id = :id and s.nextRunAt = :due and s.active = true")
	int claim(UUID id, Instant due, Instant next);
}
