package ga.lephilo.smartstay.audit;

import java.time.Instant;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.RequestInfo;

/**
 * Writes the audit log. Call it inside the transaction of the change it records, so a change
 * and its audit entry are saved (or rolled back) together.
 */
@Service
public class AuditService {

	/** A message in both languages. */
	public record Text(String en, String fr) {
	}

	/** Published for each entry; the anomaly rules read it after commit. */
	public record Recorded(String action, UUID actorId, String actor, String role, String target, Instant at) {
	}

	private final AuditEntryRepository repository;
	private final ApplicationEventPublisher publisher;

	public AuditService(AuditEntryRepository repository, ApplicationEventPublisher publisher) {
		this.repository = repository;
		this.publisher = publisher;
	}

	private AuditEntry saved(AuditEntry e) {
		AuditEntry s = repository.save(e);
		publisher.publishEvent(new Recorded(s.getAction(), s.getActorId(), s.getActor(), s.getRole(), s.getTarget(), s.getAt()));
		return s;
	}

	/** Records an action of the signed-in user. */
	@Transactional(propagation = Propagation.REQUIRED)
	public AuditEntry record(AuditCat cat, String action, String target, Text text, Risk risk) {
		return recordAs(CurrentUser.find().orElse(null), cat, action, target, text, risk);
	}

	/** Records an action of a known user who may not have a session yet (sign-in). */
	@Transactional(propagation = Propagation.REQUIRED)
	public AuditEntry recordAs(SessionUser who, AuditCat cat, String action, String target, Text text, Risk risk) {
		String actor = who == null ? "unknown" : who.name();
		String role = who == null ? "system" : who.role().wire();
		return saved(new AuditEntry(actor, who == null ? null : who.id(), role, cat, action, target, text.en(), text.fr(),
				RequestInfo.clientIp(), risk));
	}

	/** Records an action of the system itself (scheduled jobs, imports, providers). */
	@Transactional(propagation = Propagation.REQUIRED)
	public AuditEntry recordSystem(AuditCat cat, String action, String target, Text text, Risk risk) {
		return saved(new AuditEntry("system", null, "system", cat, action, target, text.en(), text.fr(), null, risk));
	}
}
