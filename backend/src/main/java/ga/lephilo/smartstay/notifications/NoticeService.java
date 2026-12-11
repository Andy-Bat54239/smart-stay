package ga.lephilo.smartstay.notifications;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.events.LiveHub;

/**
 * The notification centre. Notices are posted inside the transaction of the change they describe,
 * then pushed live to the people they are for once it commits.
 */
@Service
public class NoticeService {

	/** Front desk, plus managers and admins who oversee it. */
	public static final Set<Role> FRONT_DESK = EnumSet.of(Role.RECEPTIONIST, Role.MANAGER, Role.ADMIN);
	public static final Set<Role> HOUSEKEEPING = EnumSet.of(Role.HOUSEKEEPING, Role.MANAGER);
	public static final Set<Role> FINANCE = EnumSet.of(Role.FINANCE, Role.MANAGER);
	public static final Set<Role> ADMINS = EnumSet.of(Role.ADMIN);

	/** How far back the notification centre goes. */
	static final Duration WINDOW = Duration.ofDays(30);

	public record NoticeDto(UUID id, Instant at, String en, String fr, NoticeKind kind, Set<Role> roles, boolean read, String priority,
			String link) {

		static NoticeDto of(Notice n, boolean read, Role viewer) {
			Set<Role> roles = EnumSet.noneOf(Role.class);
			n.getRoles().forEach(r -> roles.add(Role.valueOf(r)));
			if (n.getUserId() != null && viewer != null) {
				roles.add(viewer); // a personal notice shows up for its reader's role
			}
			return new NoticeDto(n.getId(), n.getAt(), n.getEn(), n.getFr(), n.getKind(), roles, read, n.isHigh() ? "high" : null, n.getLink());
		}
	}

	/** Spring application event: pushed over the live streams after the commit. */
	record Posted(Notice notice, Set<Role> roles, UUID actorId) {
	}

	private final NoticeRepository notices;
	private final ApplicationEventPublisher publisher;
	private final LiveHub live;

	public NoticeService(NoticeRepository notices, ApplicationEventPublisher publisher, LiveHub live) {
		this.notices = notices;
		this.publisher = publisher;
		this.live = live;
	}

	/** A notice for every user with one of these roles. */
	@Transactional
	public void post(NoticeKind kind, Set<Role> roles, String en, String fr) {
		post(kind, roles, false, en, fr, null);
	}

	@Transactional
	public void post(NoticeKind kind, Set<Role> roles, boolean high, String en, String fr, String link) {
		Notice n = notices.save(new Notice(kind, high, en, fr, link, roles.stream().map(Role::name).toList(), null));
		publisher.publishEvent(new Posted(n, roles, CurrentUser.find().map(SessionUser::id).orElse(null)));
	}

	/** A notice for one person only (their access request was decided, their grant ended). */
	@Transactional
	public void postTo(UUID userId, NoticeKind kind, boolean high, String en, String fr, String link) {
		Notice n = notices.save(new Notice(kind, high, en, fr, link, List.of(), userId));
		publisher.publishEvent(new Posted(n, Set.of(), CurrentUser.find().map(SessionUser::id).orElse(null)));
	}

	@Transactional(readOnly = true)
	public List<NoticeDto> mine() {
		SessionUser me = CurrentUser.require();
		List<Notice> list = notices.visibleTo(me.role().name(), me.id(), Instant.now().minus(WINDOW));
		Set<UUID> read = list.isEmpty() ? Set.of() : new HashSet<>(notices.readAmong(me.id(), list.stream().map(Notice::getId).toList()));
		return list.stream().map(n -> NoticeDto.of(n, read.contains(n.getId()), me.role())).toList();
	}

	@Transactional
	public void markRead(UUID id) {
		SessionUser me = CurrentUser.require();
		Notice n = notices.findById(id).orElseThrow(() -> ApiException.notFound("Notice"));
		if (!n.getRoles().contains(me.role().name()) && !me.id().equals(n.getUserId())) {
			throw ApiException.notFound("Notice");
		}
		notices.markRead(id, me.id());
	}

	@Transactional
	public int markAllRead() {
		SessionUser me = CurrentUser.require();
		return notices.markAllRead(me.role().name(), me.id());
	}

	@TransactionalEventListener(fallbackExecution = true)
	void afterCommit(Posted p) {
		Notice n = p.notice();
		live.notice(NoticeDto.of(n, false, null), p.roles(), n.getUserId(), p.actorId());
	}
}
