package ga.lephilo.smartstay.rooms;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RoomRepository extends JpaRepository<Room, UUID> {

	List<Room> findAllByOrderByNumber();

	List<Room> findByTypeOrderByNumber(RoomType type);
}
