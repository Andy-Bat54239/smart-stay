package ga.lephilo.smartstay.notifications;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface NoticeRepository extends JpaRepository<Notice, UUID> {

	@Query(value = """
			SELECT n.* FROM notice n
			WHERE (CAST(:role AS text) = ANY (n.roles) OR n.user_id = :me) AND n.at > :since
			ORDER BY n.at DESC LIMIT 100""", nativeQuery = true)
	List<Notice> visibleTo(String role, UUID me, Instant since);

	@Query(value = "SELECT notice_id FROM notice_read WHERE user_id = :me AND notice_id IN (:ids)", nativeQuery = true)
	List<UUID> readAmong(UUID me, Collection<UUID> ids);

	@Modifying
	@Query(value = "INSERT INTO notice_read (notice_id, user_id) VALUES (:id, :me) ON CONFLICT DO NOTHING", nativeQuery = true)
	void markRead(UUID id, UUID me);

	@Modifying
	@Query(value = """
			INSERT INTO notice_read (notice_id, user_id)
			SELECT n.id, :me FROM notice n WHERE CAST(:role AS text) = ANY (n.roles) OR n.user_id = :me
			ON CONFLICT DO NOTHING""", nativeQuery = true)
	int markAllRead(String role, UUID me);
}
