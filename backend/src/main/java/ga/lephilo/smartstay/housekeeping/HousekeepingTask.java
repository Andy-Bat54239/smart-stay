package ga.lephilo.smartstay.housekeeping;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Cleaning one dirty room: to do → in progress → inspection → done (the room is then available). */
@Entity
@Table(name = "housekeeping_task")
public class HousekeepingTask {

	@Id
	@GeneratedValue
	private UUID id;
	@Column(nullable = false)
	private UUID roomId;
	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private TaskStage stage = TaskStage.TODO;
	private UUID assigneeId;
	@Column(nullable = false)
	private Instant createdAt = Instant.now();
	private Instant startedAt;
	private Instant cleanedAt;
	private Instant doneAt;
	private UUID inspectedBy;

	protected HousekeepingTask() {
	}

	public HousekeepingTask(UUID roomId) {
		this.roomId = roomId;
	}

	public UUID getId() { return id; }
	public UUID getRoomId() { return roomId; }
	public TaskStage getStage() { return stage; }
	public void setStage(TaskStage stage) { this.stage = stage; }
	public UUID getAssigneeId() { return assigneeId; }
	public void setAssigneeId(UUID assigneeId) { this.assigneeId = assigneeId; }
	public Instant getCreatedAt() { return createdAt; }
	public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
	public Instant getStartedAt() { return startedAt; }
	public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
	public Instant getCleanedAt() { return cleanedAt; }
	public void setCleanedAt(Instant cleanedAt) { this.cleanedAt = cleanedAt; }
	public Instant getDoneAt() { return doneAt; }
	public void setDoneAt(Instant doneAt) { this.doneAt = doneAt; }
	public UUID getInspectedBy() { return inspectedBy; }
	public void setInspectedBy(UUID inspectedBy) { this.inspectedBy = inspectedBy; }
}
