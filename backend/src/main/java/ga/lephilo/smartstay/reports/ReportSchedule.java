package ga.lephilo.smartstay.reports;

import java.time.Instant;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

/** A report emailed to staff accounts at a set time ({@link Frequency}). */
@Entity
@Table(name = "report_schedule")
public class ReportSchedule {

	@Id
	@GeneratedValue
	private UUID id;
	private String name;
	@Enumerated(EnumType.STRING)
	private ReportKind report;
	@Enumerated(EnumType.STRING)
	private Frequency frequency;
	private LocalTime sendAt;
	@Enumerated(EnumType.STRING)
	private ExportFormat format;
	private boolean active = true;
	private Instant nextRunAt;
	private Instant lastRunAt;
	private Integer lastSent;
	private Integer lastFailed;
	private Instant createdAt = Instant.now();
	private UUID createdBy;
	private String createdByName;
	@ElementCollection(fetch = FetchType.EAGER)
	@CollectionTable(name = "report_recipient", joinColumns = @JoinColumn(name = "schedule_id"))
	@Column(name = "user_id")
	private Set<UUID> recipients = new LinkedHashSet<>();

	protected ReportSchedule() {
	}

	ReportSchedule(String name, ReportKind report, Frequency frequency, LocalTime sendAt, ExportFormat format, Set<UUID> recipients, UUID createdBy,
			String createdByName) {
		this.name = name;
		this.report = report;
		this.frequency = frequency;
		this.sendAt = sendAt;
		this.format = format;
		this.recipients = new LinkedHashSet<>(recipients);
		this.createdBy = createdBy;
		this.createdByName = createdByName;
	}

	public UUID getId() { return id; }
	public String getName() { return name; }
	void setName(String name) { this.name = name; }
	public ReportKind getReport() { return report; }
	void setReport(ReportKind report) { this.report = report; }
	public Frequency getFrequency() { return frequency; }
	void setFrequency(Frequency frequency) { this.frequency = frequency; }
	public LocalTime getSendAt() { return sendAt; }
	void setSendAt(LocalTime sendAt) { this.sendAt = sendAt; }
	public ExportFormat getFormat() { return format; }
	void setFormat(ExportFormat format) { this.format = format; }
	public boolean isActive() { return active; }
	void setActive(boolean active) { this.active = active; }
	public Instant getNextRunAt() { return nextRunAt; }
	void setNextRunAt(Instant nextRunAt) { this.nextRunAt = nextRunAt; }
	public Instant getLastRunAt() { return lastRunAt; }
	public Integer getLastSent() { return lastSent; }
	public Integer getLastFailed() { return lastFailed; }
	public Instant getCreatedAt() { return createdAt; }
	public String getCreatedByName() { return createdByName; }
	public Set<UUID> getRecipients() { return recipients; }
	void setRecipients(Set<UUID> recipients) { this.recipients = new LinkedHashSet<>(recipients); }

	void ran(Instant at, int sent, int failed) {
		this.lastRunAt = at;
		this.lastSent = sent;
		this.lastFailed = failed;
	}
}
