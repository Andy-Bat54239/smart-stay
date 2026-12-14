package ga.lephilo.smartstay.assistant;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.assistant.AssistantClient.FaqItem;
import ga.lephilo.smartstay.assistant.AssistantClient.TurnRequest;
import ga.lephilo.smartstay.assistant.AssistantStore.Conversation;
import ga.lephilo.smartstay.assistant.AssistantStore.Faq;
import ga.lephilo.smartstay.assistant.AssistantStore.Message;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.common.Money;
import ga.lephilo.smartstay.common.RequestInfo;
import ga.lephilo.smartstay.common.WireEnum;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.notifications.NoticeService;
import ga.lephilo.smartstay.reservations.ReservationDtos.NewReservation;
import ga.lephilo.smartstay.reservations.ReservationDtos.ReservationDto;
import ga.lephilo.smartstay.reservations.ReservationService;
import ga.lephilo.smartstay.reservations.ResStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Philo's conversations: who may read and write them, one AI turn relayed from the Python service as
 * Server-Sent Events, the reception taking a conversation over, the proposals a guest confirms, the FAQ and
 * the numbers on the Assistant page.
 */
@Service
public class AssistantService {

	private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
	private static final TypeReference<List<Map<String, Object>>> LIST = new TypeReference<>() {
	};
	private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
	};

	public record Started(UUID id, String key) {
	}

	public record MessageDto(UUID id, String author, String text, List<Map<String, Object>> cards, String staffName, Integer rating,
			Instant at) {
	}

	public record ConversationDto(UUID id, String audience, String lang, ChatStatus status, String topic, String assignedName,
			String guestName, List<MessageDto> messages, Map<UUID, Map<String, Object>> proposals) {
	}

	public record FaqDto(UUID id, String questionEn, String answerEn, String questionFr, String answerFr, int sort, String updatedBy,
			Instant updatedAt) {
	}

	public record FaqRequest(String questionEn, String answerEn, String questionFr, String answerFr, Integer sort) {
	}

	public record Stats(int days, int conversations, int escalated, double escalationRate, int aiReplies, int up, int down,
			List<Map<String, Object>> topics, int unanswered, long inputTokens, long outputTokens, long cacheReadTokens) {
	}

	private final AssistantStore store;
	private final AssistantClient client;
	private final ToolTokens tokens;
	private final AssistantProperties props;
	private final VisitorLimiter limiter;
	private final PermissionService permissions;
	private final NoticeService notices;
	private final AuditService audit;
	private final Live live;
	private final HotelClock clock;
	private final JsonMapper json;
	private final GuestRepository guests;
	private final ReservationService reservations;
	private final TransactionTemplate tx;
	private final SecureRandom random = new SecureRandom();
	private final Set<UUID> replying = ConcurrentHashMap.newKeySet();
	private final ExecutorService turns = Executors.newVirtualThreadPerTaskExecutor();

	public AssistantService(AssistantStore store, AssistantClient client, ToolTokens tokens, AssistantProperties props, VisitorLimiter limiter,
			PermissionService permissions, NoticeService notices, AuditService audit, Live live, HotelClock clock, JsonMapper json,
			GuestRepository guests, ReservationService reservations, TransactionTemplate tx) {
		this.store = store;
		this.client = client;
		this.tokens = tokens;
		this.props = props;
		this.limiter = limiter;
		this.permissions = permissions;
		this.notices = notices;
		this.audit = audit;
		this.live = live;
		this.clock = clock;
		this.json = json;
		this.guests = guests;
		this.reservations = reservations;
		this.tx = tx;
	}

	// ── Conversations ────────────────────────────────────────────────────────

	/** A new conversation: signed-in people need assistant access; visitors get a secret key to come back with. */
	@Transactional
	public Started start(String lang) {
		String l = lang(lang);
		SessionUser me = CurrentUser.find().orElse(null);
		UUID id = UUID.randomUUID();
		if (me == null) {
			if (!limiter.allow(RequestInfo.clientIp())) {
				throw busy();
			}
			byte[] bytes = new byte[24];
			random.nextBytes(bytes);
			String key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
			store.createConversation(id, null, sha256(key), null, Audience.VISITOR, l);
			return new Started(id, key);
		}
		if (!permissions.allows(me, Module.ASSISTANT, Perm.VIEW)) {
			throw forbidden();
		}
		Audience audience = me.role().isStaff() ? Audience.STAFF : Audience.GUEST;
		store.createConversation(id, me.id(), null, me.guestId(), audience, l);
		return new Started(id, null);
	}

	/** The signed-in person's latest open conversation, if any. */
	@Transactional(readOnly = true)
	public ConversationDto current() {
		SessionUser me = CurrentUser.require();
		return store.latestOpen(me.id()).map(this::dto).orElse(null);
	}

	@Transactional(readOnly = true)
	public ConversationDto get(UUID id, String visitorKey) {
		Conversation c = conversation(id);
		if (!isOwner(c, visitorKey) && !staffCanRead(c)) {
			throw ApiException.notFound("Conversation");
		}
		return dto(c);
	}

	/**
	 * Stores the person's message and, if Philo answers this conversation, streams its reply: events
	 * {@code text}, {@code tool}, {@code card}, {@code escalate}, {@code reset}, then {@code done} (with the stored
	 * message id and the conversation's status) or {@code error} (with a {@code code}). While the reception
	 * holds the conversation the stream only says {@code queued}.
	 */
	public SseEmitter send(UUID id, String visitorKey, String text, String lang) {
		String message = text == null ? "" : text.strip();
		if (message.isEmpty()) {
			throw ApiException.badRequest("message-required", "Write a message");
		}
		if (message.length() > props.maxMessage()) {
			throw ApiException.badRequest("message-too-long", "Messages are limited to " + props.maxMessage() + " characters");
		}
		Conversation c = conversation(id);
		if (!isOwner(c, visitorKey)) {
			throw ApiException.notFound("Conversation");
		}
		SessionUser me = c.userId() == null ? null : CurrentUser.require();
		if (me == null && !limiter.allow(RequestInfo.clientIp())) {
			throw busy();
		}
		if (!replying.add(id)) {
			throw ApiException.conflict("assistant-replying", "Philo is still answering your last message");
		}
		String l = lang == null ? c.lang() : lang(lang);
		SseEmitter emitter = new SseEmitter(props.turnTimeout().plus(Duration.ofSeconds(15)).toMillis());
		try {
			List<Map<String, Object>> history = history(c.id());
			ChatStatus status = tx.execute(s -> {
				store.addMessage(c.id(), "PERSON", message, null, null, null, null, null, null);
				ChatStatus now = c.status();
				if (now == ChatStatus.CLOSED) {
					store.setStatus(c.id(), ChatStatus.AI, null);
					now = ChatStatus.AI;
				}
				if (now != ChatStatus.AI || c.audience() != Audience.STAFF) {
					live.changed(Topic.ASSISTANT);
				}
				return now;
			});
			if (status != ChatStatus.AI) {
				emit(emitter, "queued", Map.of("status", status));
				emitter.complete();
				replying.remove(id);
				return emitter;
			}
			Instant dayStart = clock.today().atStartOfDay(clock.zone()).toInstant();
			if (store.aiTurnsSince(dayStart) >= props.dailyTurns()) {
				log.warn("Assistant daily limit of {} replies reached", props.dailyTurns());
				emit(emitter, "error", Map.of("code", "assistant-offline"));
				emitter.complete();
				replying.remove(id);
				return emitter;
			}
			TurnRequest request = request(c, me, l, history, message);
			turns.submit(() -> runTurn(c, l, message, request, emitter));
			return emitter;
		}
		catch (RuntimeException ex) {
			replying.remove(id);
			throw ex;
		}
	}

	private void runTurn(Conversation c, String lang, String message, TurnRequest request, SseEmitter emitter) {
		AtomicReference<Map<String, Object>> done = new AtomicReference<>();
		AtomicReference<String> error = new AtomicReference<>();
		try {
			client.turn(request, event -> {
				String type = String.valueOf(event.get("type"));
				switch (type) {
					case "done" -> done.set(event);
					case "error" -> error.set(String.valueOf(event.getOrDefault("code", "assistant-failed")));
					case "text", "tool", "card", "escalate", "reset" -> {
						Map<String, Object> data = new LinkedHashMap<>(event);
						data.remove("type");
						emit(emitter, type, data);
					}
					default -> {
					}
				}
			});
		}
		catch (AssistantClient.Unavailable ex) {
			log.warn("Assistant unavailable: {}", ex.getMessage());
			error.set("assistant-offline");
		}
		catch (RuntimeException ex) {
			log.error("Assistant turn failed", ex);
			error.set("assistant-failed");
		}
		finally {
			tokens.revoke(request.toolToken());
		}
		try {
			if (done.get() != null) {
				Map<String, Object> d = done.get();
				UUID messageId = tx.execute(s -> saveReply(c, lang, message, d));
				Conversation now = store.conversation(c.id()).orElse(c);
				emit(emitter, "done", Map.of("messageId", messageId, "status", now.status()));
			}
			else {
				emit(emitter, "error", Map.of("code", error.get() == null ? "assistant-failed" : error.get()));
			}
		}
		catch (RuntimeException ex) {
			log.error("Could not store the assistant's reply", ex);
			emit(emitter, "error", Map.of("code", "assistant-failed"));
		}
		finally {
			replying.remove(c.id());
			emitter.complete();
		}
	}

	@SuppressWarnings("unchecked")
	private UUID saveReply(Conversation c, String lang, String message, Map<String, Object> d) {
		List<String> tools = (List<String>) d.getOrDefault("tools", List.of());
		Map<String, Object> u = (Map<String, Object>) d.getOrDefault("usage", Map.of());
		var usage = new AssistantStore.Usage(String.valueOf(d.getOrDefault("model", "")), num(u.get("input")), num(u.get("output")),
				num(u.get("cacheRead")), num(u.get("cacheWrite")));
		UUID id = store.addMessage(c.id(), "AI", String.valueOf(d.getOrDefault("text", "")), json.writeValueAsString(d.get("messages")),
				json.writeValueAsString(d.getOrDefault("cards", List.of())), json.writeValueAsString(tools), null, null, usage);
		store.afterTurn(c.id(), c.audience() == Audience.STAFF || c.topic() == null || "other".equals(c.topic())
				? Topics.classify(tools, message, c.audience()) : null, lang);
		if (c.audience() != Audience.STAFF) {
			live.changed(Topic.ASSISTANT);
		}
		return id;
	}

	private TurnRequest request(Conversation c, SessionUser me, String lang, List<Map<String, Object>> history, String message) {
		List<String> modules = me == null || !me.role().isStaff() ? List.of()
				: Arrays.stream(Module.values()).filter(m -> permissions.allows(me, m, Perm.VIEW)).map(Module::wire).toList();
		List<FaqItem> faq = store.faq().stream().map(f -> new FaqItem(f.questionEn(), f.answerEn())).toList();
		String token = tokens.mint(c.id(), c.audience(), me, lang);
		String first = me == null ? "" : me.name().strip().split("\\s+")[0];
		return new TurnRequest(c.id().toString(), c.audience().wire(), me == null ? "visitor" : me.role().wire(), modules, lang,
				clock.today().toString(), first, faq, history, message, token);
	}

	/** The stored conversation as Claude messages: Philo's turns as they were, the rest as notes from the person's side. */
	private List<Map<String, Object>> history(UUID conversationId) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (Message m : store.recent(conversationId, props.history())) {
			switch (m.author()) {
				case "PERSON" -> out.add(user(m.text()));
				case "AI" -> {
					if (m.claude() != null) {
						out.addAll(json.readValue(m.claude(), LIST));
					}
				}
				case "STAFF" -> out.add(user("(Note: " + m.staffName() + " from the reception replied in this chat: \"" + m.text() + "\")"));
				default -> out.add(user("(Note: " + m.text() + ")"));
			}
		}
		return out;
	}

	private static Map<String, Object> user(String text) {
		return Map.of("role", "user", "content", List.of(Map.of("type", "text", "text", text)));
	}

	// ── Escalation and the staff inbox ───────────────────────────────────────

	/** The "Talk to a person" button. */
	@Transactional
	public ConversationDto escalate(UUID id, String visitorKey, String reason) {
		Conversation c = conversation(id);
		if (!isOwner(c, visitorKey)) {
			throw ApiException.notFound("Conversation");
		}
		if (c.audience() == Audience.STAFF) {
			throw ApiException.badRequest("not-a-guest-chat", "Staff conversations can't be handed to the reception");
		}
		escalate(c, reason == null || reason.isBlank() ? "Asked for a person" : reason);
		return dto(conversation(id));
	}

	/** Hands a guest or visitor conversation to the reception (also the {@code escalate_to_staff} tool). */
	void escalate(Conversation c, String reason) {
		if (c.status() == ChatStatus.WAITING || c.status() == ChatStatus.STAFF) {
			return;
		}
		String clean = reason.length() > 300 ? reason.substring(0, 300) : reason;
		store.escalate(c.id(), clean);
		event(c.id(), "Philo called the reception", "Philo a appelé la réception");
		String who = who(c);
		notices.post(NoticeKind.AI, NoticeService.FRONT_DESK, true,
				"Chat needs a person: " + who + " — " + clean, "Une conversation attend la réception : " + who + " — " + clean, "/assistant");
		live.changed(Topic.ASSISTANT);
		if (c.userId() != null) {
			live.chat(c.userId(), c.id());
		}
	}

	@Transactional(readOnly = true)
	public List<AssistantStore.InboxRow> inbox() {
		requireStaff();
		return store.inbox();
	}

	@Transactional
	public ConversationDto take(UUID id) {
		SessionUser me = requireStaff();
		Conversation c = guestConversation(id);
		if (c.status() == ChatStatus.STAFF && me.id().equals(c.assignedTo())) {
			return dto(c);
		}
		if (c.status() == ChatStatus.STAFF) {
			throw ApiException.conflict("conversation-taken", (c.assignedName() == null ? "Someone" : c.assignedName()) + " is already answering");
		}
		takeOver(c, me);
		return dto(conversation(id));
	}

	private void takeOver(Conversation c, SessionUser me) {
		store.setStatus(c.id(), ChatStatus.STAFF, me.id());
		String first = me.name().strip().split("\\s+")[0];
		event(c.id(), first + " from the reception joined the chat", first + " de la réception a rejoint la conversation");
		audit.record(AuditCat.GUEST_DATA, "assistant.take", c.id().toString(),
				new Text("Took over the chat with " + who(c), "Conversation avec " + who(c) + " reprise"), null);
		changed(c);
	}

	@Transactional
	public ConversationDto reply(UUID id, String text) {
		SessionUser me = requireStaff();
		String message = text == null ? "" : text.strip();
		if (message.isEmpty()) {
			throw ApiException.badRequest("message-required", "Write a message");
		}
		if (message.length() > props.maxMessage()) {
			throw ApiException.badRequest("message-too-long", "Messages are limited to " + props.maxMessage() + " characters");
		}
		Conversation c = guestConversation(id);
		if (c.status() == ChatStatus.STAFF && !me.id().equals(c.assignedTo())) {
			throw ApiException.conflict("conversation-taken", (c.assignedName() == null ? "Someone" : c.assignedName()) + " is already answering");
		}
		if (c.status() != ChatStatus.STAFF) {
			takeOver(c, me);
		}
		store.addMessage(c.id(), "STAFF", message, null, null, null, me.id(), me.name().strip().split("\\s+")[0], null);
		audit.record(AuditCat.GUEST_DATA, "assistant.reply", c.id().toString(),
				new Text("Replied in the chat with " + who(c), "Réponse dans la conversation avec " + who(c)), null);
		changed(c);
		return dto(conversation(id));
	}

	/** Hands the conversation back to Philo. */
	@Transactional
	public ConversationDto release(UUID id) {
		requireStaff();
		Conversation c = guestConversation(id);
		store.setStatus(c.id(), ChatStatus.AI, null);
		event(c.id(), "Philo is back in the chat", "Philo reprend la conversation");
		audit.record(AuditCat.GUEST_DATA, "assistant.release", c.id().toString(),
				new Text("Handed the chat with " + who(c) + " back to Philo", "Conversation avec " + who(c) + " rendue à Philo"), null);
		changed(c);
		return dto(conversation(id));
	}

	@Transactional
	public ConversationDto close(UUID id) {
		requireStaff();
		Conversation c = guestConversation(id);
		store.setStatus(c.id(), ChatStatus.CLOSED, null);
		event(c.id(), "The reception closed the conversation", "La réception a clôturé la conversation");
		audit.record(AuditCat.GUEST_DATA, "assistant.close", c.id().toString(),
				new Text("Closed the chat with " + who(c), "Conversation avec " + who(c) + " clôturée"), null);
		changed(c);
		return dto(conversation(id));
	}

	private void changed(Conversation c) {
		live.changed(Topic.ASSISTANT);
		if (c.userId() != null) {
			live.chat(c.userId(), c.id());
		}
	}

	// ── Ratings and proposals ────────────────────────────────────────────────

	@Transactional
	public void rate(UUID messageId, String visitorKey, Integer value) {
		Message m = store.message(messageId).orElseThrow(() -> ApiException.notFound("Message"));
		if (!isOwner(conversation(m.conversationId()), visitorKey) || !"AI".equals(m.author())) {
			throw ApiException.notFound("Message");
		}
		if (value != null && value != 1 && value != -1 && value != 0) {
			throw ApiException.badRequest("invalid-rating", "A rating is 1, -1 or 0");
		}
		store.rate(messageId, value == null || value == 0 ? null : value);
	}

	/** Books or cancels what Philo proposed, once, for the guest it was proposed to. */
	@Transactional
	public Map<String, Object> confirm(UUID proposalId) {
		SessionUser me = CurrentUser.require();
		var p = store.claim(proposalId, me.id()).orElseThrow(() -> {
			var existing = store.proposal(proposalId).filter(x -> x.userId().equals(me.id()))
				.orElseThrow(() -> ApiException.notFound("Proposal"));
			return "DONE".equals(existing.status()) ? ApiException.conflict("proposal-used", "This was already confirmed")
					: ApiException.conflict("proposal-expired", "This proposal has expired: ask Philo again");
		});
		Map<String, Object> payload = json.readValue(p.payload(), MAP);
		ReservationDto r;
		if ("BOOKING".equals(p.kind())) {
			@SuppressWarnings("unchecked")
			List<String> addOns = (List<String>) payload.getOrDefault("addOns", List.of());
			r = reservations.create(new NewReservation(null, null, WireEnum.parse(RoomType.class, (String) payload.get("roomType")), null,
					java.time.LocalDate.parse((String) payload.get("checkIn")), java.time.LocalDate.parse((String) payload.get("checkOut")),
					num(payload.get("adults")), null, addOns, (String) payload.get("note")));
			event(p.conversationId(), "The guest confirmed: booking " + r.ref() + " was created",
					"Le client a confirmé : la réservation " + r.ref() + " a été créée");
		}
		else {
			r = reservations.changeStatus(UUID.fromString((String) payload.get("reservationId")), ResStatus.CANCELLED);
			event(p.conversationId(), "The guest confirmed: booking " + r.ref() + " was cancelled",
					"Le client a confirmé : la réservation " + r.ref() + " a été annulée");
			if (r.paid() > 0) {
				notices.post(NoticeKind.PAYMENT, NoticeService.FINANCE, true,
						r.ref() + " was cancelled through the assistant with " + Money.fcfa(r.paid()) + " paid: check the refund",
						r.ref() + " a été annulée via l'assistant avec " + Money.fcfa(r.paid()) + " payés : vérifiez le remboursement", "/billing");
			}
		}
		store.proposalDone(p.id(), r.id(), r.ref());
		live.changed(Topic.ASSISTANT);
		return Map.of("ref", r.ref(), "reservationId", r.id(), "status", r.status());
	}

	/** Stores a proposal from the {@code propose_booking}/{@code propose_cancellation} tools; the guest confirms it. */
	UUID propose(UUID conversationId, UUID userId, String kind, Map<String, Object> payload) {
		UUID id = UUID.randomUUID();
		store.addProposal(id, conversationId, userId, kind, json.writeValueAsString(payload), Instant.now().plus(props.proposalTtl()));
		return id;
	}

	Instant proposalExpiry() {
		return Instant.now().plus(props.proposalTtl());
	}

	void noteUnanswered(UUID conversationId, String question, String lang) {
		store.addUnanswered(conversationId, question.length() > 500 ? question.substring(0, 500) : question, lang);
		live.changed(Topic.ASSISTANT);
	}

	Conversation conversationForTool(UUID id) {
		return conversation(id);
	}

	// ── FAQ, unanswered questions, stats ─────────────────────────────────────

	@Transactional(readOnly = true)
	public List<FaqDto> faq() {
		requireStaff();
		return store.faq().stream().map(AssistantService::faqDto).toList();
	}

	@Transactional
	public FaqDto addFaq(FaqRequest req) {
		SessionUser me = requireStaff();
		Faq f = faq(UUID.randomUUID(), req, req.sort() == null ? store.nextFaqSort() : req.sort(), me);
		store.saveFaq(f, true);
		audit.record(AuditCat.SETTINGS, "assistant.faq.add", f.id().toString(),
				new Text("Added FAQ: " + f.questionEn(), "FAQ ajoutée : " + f.questionFr()), null);
		live.changed(Topic.ASSISTANT);
		return faqDto(store.faq(f.id()).orElseThrow());
	}

	@Transactional
	public FaqDto updateFaq(UUID id, FaqRequest req) {
		SessionUser me = requireStaff();
		Faq old = store.faq(id).orElseThrow(() -> ApiException.notFound("FAQ entry"));
		Faq f = faq(id, req, req.sort() == null ? old.sort() : req.sort(), me);
		store.saveFaq(f, false);
		audit.record(AuditCat.SETTINGS, "assistant.faq.update", id.toString(),
				new Text("Updated FAQ: " + f.questionEn(), "FAQ modifiée : " + f.questionFr()), null);
		live.changed(Topic.ASSISTANT);
		return faqDto(store.faq(id).orElseThrow());
	}

	@Transactional
	public void deleteFaq(UUID id) {
		requireStaff();
		Faq old = store.faq(id).orElseThrow(() -> ApiException.notFound("FAQ entry"));
		store.deleteFaq(id);
		audit.record(AuditCat.SETTINGS, "assistant.faq.delete", id.toString(),
				new Text("Deleted FAQ: " + old.questionEn(), "FAQ supprimée : " + old.questionFr()), null);
		live.changed(Topic.ASSISTANT);
	}

	@Transactional(readOnly = true)
	public List<AssistantStore.Unanswered> unanswered() {
		requireStaff();
		return store.unanswered();
	}

	@Transactional
	public void resolveUnanswered(UUID id) {
		SessionUser me = requireStaff();
		if (!store.resolveUnanswered(id, me.name())) {
			throw ApiException.notFound("Question");
		}
		live.changed(Topic.ASSISTANT);
	}

	@Transactional(readOnly = true)
	public Stats stats(int days) {
		requireStaff();
		int d = Math.max(1, Math.min(days, 90));
		Instant since = clock.today().minusDays(d - 1L).atStartOfDay(clock.zone()).toInstant();
		var t = store.totals(since);
		double rate = t.conversations() == 0 ? 0 : Math.round(1000.0 * t.escalated() / t.conversations()) / 10.0;
		return new Stats(d, t.conversations(), t.escalated(), rate, t.aiReplies(), t.up(), t.down(), store.topics(since),
				store.unanswered().size(), t.inputTokens(), t.outputTokens(), t.cacheRead());
	}

	/**
	 * Deletes conversations nobody touched for the retention period: visitors' after {@code visitor-retention},
	 * the others after the months set in Security → settings (run nightly by {@code security/RetentionService}).
	 */
	@Transactional
	public int purge(int otherMonths) {
		Instant now = Instant.now();
		Instant others = java.time.ZonedDateTime.now(clock.zone()).minusMonths(otherMonths).toInstant();
		return store.purge(now.minus(props.visitorRetention()), others);
	}

	// ── Helpers ──────────────────────────────────────────────────────────────

	private ConversationDto dto(Conversation c) {
		List<MessageDto> messages = store.messages(c.id()).stream()
			.map(m -> new MessageDto(m.id(), m.author().toLowerCase(), m.text(), json.readValue(m.cards(), LIST), m.staffName(), m.rating(), m.at()))
			.toList();
		return new ConversationDto(c.id(), c.audience().wire(), c.lang(), c.status(), c.topic(), c.assignedName(), guestName(c), messages,
				store.proposalStates(c.id()));
	}

	private String guestName(Conversation c) {
		return c.guestId() == null ? null : guests.findById(c.guestId()).map(g -> g.getName()).orElse(null);
	}

	private String who(Conversation c) {
		String name = guestName(c);
		return name != null ? name : c.audience() == Audience.VISITOR ? "a visitor" : "a guest";
	}

	private void event(UUID conversationId, String en, String fr) {
		store.addMessage(conversationId, "EVENT", en, null, json.writeValueAsString(List.of(Map.of("kind", "event", "en", en, "fr", fr))),
				null, null, null, null);
	}

	private Conversation conversation(UUID id) {
		return store.conversation(id).orElseThrow(() -> ApiException.notFound("Conversation"));
	}

	private Conversation guestConversation(UUID id) {
		Conversation c = conversation(id);
		if (c.audience() == Audience.STAFF) {
			throw ApiException.notFound("Conversation");
		}
		return c;
	}

	private boolean isOwner(Conversation c, String visitorKey) {
		if (c.userId() != null) {
			return CurrentUser.find().map(u -> u.id().equals(c.userId())).orElse(false);
		}
		return visitorKey != null && MessageDigest.isEqual(sha256(visitorKey).getBytes(StandardCharsets.UTF_8),
				c.visitorKeyHash().getBytes(StandardCharsets.UTF_8));
	}

	private boolean staffCanRead(Conversation c) {
		return c.audience() != Audience.STAFF && CurrentUser.find()
			.filter(u -> u.role().isStaff() && permissions.allows(u, Module.ASSISTANT, Perm.VIEW)).isPresent();
	}

	/** Staff only (guests have assistant access too, for their own chat). The matrix is checked by the controller. */
	private static SessionUser requireStaff() {
		SessionUser me = CurrentUser.require();
		if (!me.role().isStaff()) {
			throw forbidden();
		}
		return me;
	}

	private static Faq faq(UUID id, FaqRequest req, int sort, SessionUser me) {
		String qe = need(req.questionEn()), ae = need(req.answerEn()), qf = need(req.questionFr()), af = need(req.answerFr());
		return new Faq(id, qe, ae, qf, af, sort, me.name(), null);
	}

	private static String need(String s) {
		if (s == null || s.isBlank()) {
			throw ApiException.badRequest("faq-incomplete", "Write the question and the answer in English and French");
		}
		if (s.length() > 2000) {
			throw ApiException.badRequest("faq-too-long", "Keep each question and answer under 2 000 characters");
		}
		return s.strip();
	}

	private static FaqDto faqDto(Faq f) {
		return new FaqDto(f.id(), f.questionEn(), f.answerEn(), f.questionFr(), f.answerFr(), f.sort(), f.updatedBy(), f.updatedAt());
	}

	private void emit(SseEmitter emitter, String name, Object data) {
		try {
			emitter.send(SseEmitter.event().name(name).data(data));
		}
		catch (IOException | IllegalStateException ex) {
			log.debug("Chat stream closed: {}", ex.getMessage()); // the reply is still stored
		}
	}

	private static String lang(String lang) {
		return "fr".equalsIgnoreCase(lang) ? "fr" : "en";
	}

	private static int num(Object o) {
		return o instanceof Number n ? n.intValue() : 0;
	}

	static String sha256(String s) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static ApiException busy() {
		return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "assistant-busy", "Too many messages: try again in a while or call the reception");
	}

	private static ApiException forbidden() {
		return new ApiException(HttpStatus.FORBIDDEN, "forbidden", "You don't have access to this");
	}
}
