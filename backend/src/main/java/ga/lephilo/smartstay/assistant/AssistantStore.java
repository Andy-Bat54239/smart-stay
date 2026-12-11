package ga.lephilo.smartstay.assistant;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The assistant's tables (V19), through plain SQL. JSON columns are passed as text. */
@Component
class AssistantStore {

	record Conversation(UUID id, UUID userId, String visitorKeyHash, UUID guestId, Audience audience, String lang, ChatStatus status,
			String topic, UUID assignedTo, String assignedName, String escalationReason, Instant escalatedAt, Instant createdAt,
			Instant updatedAt) {
	}

	record Message(UUID id, long seq, UUID conversationId, String author, String text, String claude, String cards, String tools,
			String staffName, Integer rating, Instant at) {
	}

	record Usage(String model, int input, int output, int cacheRead, int cacheWrite) {
	}

	record Proposal(UUID id, UUID conversationId, UUID userId, String kind, String payload, String status, String ref, Instant expiresAt) {
	}

	record Faq(UUID id, String questionEn, String answerEn, String questionFr, String answerFr, int sort, String updatedBy, Instant updatedAt) {
	}

	record Unanswered(UUID id, UUID conversationId, String question, String lang, Instant at) {
	}

	record InboxRow(UUID id, Audience audience, String guestName, String lang, ChatStatus status, String topic, UUID assignedTo,
			String assignedName, String escalationReason, Instant escalatedAt, String lastText, String lastAuthor, Instant updatedAt, int messages) {
	}

	private static final String CONVERSATION = """
			SELECT c.*, u.name AS assigned_name FROM assistant_conversation c
			LEFT JOIN app_user u ON u.id = c.assigned_to""";

	private final JdbcClient jdbc;

	AssistantStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	// ── Conversations ────────────────────────────────────────────────────────

	void createConversation(UUID id, UUID userId, String keyHash, UUID guestId, Audience audience, String lang) {
		jdbc.sql("""
				INSERT INTO assistant_conversation (id, user_id, visitor_key_hash, guest_id, audience, lang)
				VALUES (:id, :user, :key, :guest, :audience, :lang)""")
			.param("id", id).param("user", userId).param("key", keyHash).param("guest", guestId)
			.param("audience", audience.name()).param("lang", lang.toUpperCase())
			.update();
	}

	Optional<Conversation> conversation(UUID id) {
		return jdbc.sql(CONVERSATION + " WHERE c.id = :id").param("id", id).query(AssistantStore::conversation).optional();
	}

	/** The person's latest conversation that isn't closed. */
	Optional<Conversation> latestOpen(UUID userId) {
		return jdbc.sql(CONVERSATION + " WHERE c.user_id = :user AND c.status <> 'CLOSED' ORDER BY c.updated_at DESC LIMIT 1")
			.param("user", userId).query(AssistantStore::conversation).optional();
	}

	void setStatus(UUID id, ChatStatus status, UUID assignedTo) {
		jdbc.sql("UPDATE assistant_conversation SET status = :status, assigned_to = :staff, updated_at = now() WHERE id = :id")
			.param("id", id).param("status", status.name()).param("staff", assignedTo).update();
	}

	void escalate(UUID id, String reason) {
		jdbc.sql("""
				UPDATE assistant_conversation SET status = 'WAITING', assigned_to = NULL, escalation_reason = :reason, topic = coalesce(topic, 'escalation'),
				escalated_at = now(), updated_at = now() WHERE id = :id""")
			.param("id", id).param("reason", reason).update();
	}

	void afterTurn(UUID id, String topic, String lang) {
		jdbc.sql("UPDATE assistant_conversation SET topic = coalesce(:topic, topic), lang = :lang, updated_at = now() WHERE id = :id")
			.param("id", id).param("topic", topic).param("lang", lang.toUpperCase()).update();
	}

	void touch(UUID id) {
		jdbc.sql("UPDATE assistant_conversation SET updated_at = now() WHERE id = :id").param("id", id).update();
	}

	List<InboxRow> inbox() {
		return jdbc.sql("""
				SELECT c.id, c.audience, g.name AS guest_name, c.lang, c.status, c.topic, c.assigned_to, u.name AS assigned_name,
				       c.escalation_reason, c.escalated_at, c.updated_at, m.text AS last_text, m.author AS last_author,
				       (SELECT count(*) FROM assistant_message x WHERE x.conversation_id = c.id AND x.author <> 'EVENT') AS n
				FROM assistant_conversation c
				LEFT JOIN guest g ON g.id = c.guest_id
				LEFT JOIN app_user u ON u.id = c.assigned_to
				LEFT JOIN LATERAL (SELECT text, author FROM assistant_message WHERE conversation_id = c.id AND author <> 'EVENT'
				                   ORDER BY seq DESC LIMIT 1) m ON true
				WHERE c.audience <> 'STAFF'
				  AND (c.status IN ('WAITING', 'STAFF') OR c.updated_at > now() - interval '7 days')
				  AND EXISTS (SELECT 1 FROM assistant_message y WHERE y.conversation_id = c.id)
				ORDER BY (c.status = 'WAITING') DESC, (c.status = 'STAFF') DESC, c.updated_at DESC
				LIMIT 100""")
			.query((rs, i) -> new InboxRow(rs.getObject("id", UUID.class), Audience.valueOf(rs.getString("audience")),
					rs.getString("guest_name"), rs.getString("lang").toLowerCase(), ChatStatus.valueOf(rs.getString("status")),
					rs.getString("topic"), rs.getObject("assigned_to", UUID.class), rs.getString("assigned_name"),
					rs.getString("escalation_reason"), instant(rs, "escalated_at"), rs.getString("last_text"), rs.getString("last_author"),
					instant(rs, "updated_at"), rs.getInt("n")))
			.list();
	}

	int purge(Instant visitorsBefore, Instant othersBefore) {
		return jdbc.sql("""
				DELETE FROM assistant_conversation
				WHERE (audience = 'VISITOR' AND updated_at < :visitors) OR (audience <> 'VISITOR' AND updated_at < :others)""")
			.param("visitors", Timestamp.from(visitorsBefore)).param("others", Timestamp.from(othersBefore)).update();
	}

	// ── Messages ─────────────────────────────────────────────────────────────

	UUID addMessage(UUID conversationId, String author, String text, String claude, String cards, String tools, UUID staffId,
			String staffName, Usage usage) {
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO assistant_message (id, conversation_id, author, text, claude, cards, tools, staff_id, staff_name,
				                               model, input_tokens, output_tokens, cache_read_tokens, cache_write_tokens)
				VALUES (:id, :conv, :author, :text, CAST(:claude AS jsonb), CAST(:cards AS jsonb), CAST(:tools AS jsonb), :staff, :staffName,
				        :model, :input, :output, :cacheRead, :cacheWrite)""")
			.param("id", id).param("conv", conversationId).param("author", author).param("text", text)
			.param("claude", claude).param("cards", cards == null ? "[]" : cards).param("tools", tools == null ? "[]" : tools)
			.param("staff", staffId).param("staffName", staffName)
			.param("model", usage == null ? null : usage.model())
			.param("input", usage == null ? null : usage.input())
			.param("output", usage == null ? null : usage.output())
			.param("cacheRead", usage == null ? null : usage.cacheRead())
			.param("cacheWrite", usage == null ? null : usage.cacheWrite())
			.update();
		touch(conversationId);
		return id;
	}

	List<Message> messages(UUID conversationId) {
		return jdbc.sql("SELECT * FROM assistant_message WHERE conversation_id = :id ORDER BY seq")
			.param("id", conversationId).query(AssistantStore::message).list();
	}

	/** The last {@code limit} messages, oldest first. */
	List<Message> recent(UUID conversationId, int limit) {
		List<Message> list = new ArrayList<>(jdbc.sql("SELECT * FROM assistant_message WHERE conversation_id = :id ORDER BY seq DESC LIMIT :n")
			.param("id", conversationId).param("n", limit).query(AssistantStore::message).list());
		Collections.reverse(list);
		return list;
	}

	Optional<Message> message(UUID id) {
		return jdbc.sql("SELECT * FROM assistant_message WHERE id = :id").param("id", id).query(AssistantStore::message).optional();
	}

	void rate(UUID id, Integer rating) {
		jdbc.sql("UPDATE assistant_message SET rating = :r WHERE id = :id").param("id", id).param("r", rating).update();
	}

	int aiTurnsSince(Instant since) {
		return jdbc.sql("SELECT count(*) FROM assistant_message WHERE author = 'AI' AND at >= :since")
			.param("since", Timestamp.from(since)).query(Integer.class).single();
	}

	// ── Proposals ────────────────────────────────────────────────────────────

	void addProposal(UUID id, UUID conversationId, UUID userId, String kind, String payload, Instant expires) {
		jdbc.sql("""
				INSERT INTO assistant_proposal (id, conversation_id, user_id, kind, payload, expires_at)
				VALUES (:id, :conv, :user, :kind, CAST(:payload AS jsonb), :expires)""")
			.param("id", id).param("conv", conversationId).param("user", userId).param("kind", kind)
			.param("payload", payload).param("expires", Timestamp.from(expires)).update();
	}

	Optional<Proposal> proposal(UUID id) {
		return jdbc.sql("SELECT * FROM assistant_proposal WHERE id = :id").param("id", id).query(AssistantStore::proposal).optional();
	}

	/** Takes an open, unexpired proposal of this user (row lock): empty if it was already used or expired. */
	Optional<Proposal> claim(UUID id, UUID userId) {
		return jdbc.sql("""
				UPDATE assistant_proposal SET status = 'DONE', done_at = now()
				WHERE id = :id AND user_id = :user AND status = 'OPEN' AND expires_at > now()
				RETURNING *""")
			.param("id", id).param("user", userId).query(AssistantStore::proposal).optional();
	}

	void proposalDone(UUID id, UUID reservationId, String ref) {
		jdbc.sql("UPDATE assistant_proposal SET reservation_id = :res, ref = :ref WHERE id = :id")
			.param("id", id).param("res", reservationId).param("ref", ref).update();
	}

	/** Each proposal of the conversation: {@code booked/cancelled}, {@code open} or {@code expired}, and the booking ref. */
	Map<UUID, Map<String, Object>> proposalStates(UUID conversationId) {
		Map<UUID, Map<String, Object>> out = new HashMap<>();
		jdbc.sql("SELECT * FROM assistant_proposal WHERE conversation_id = :id").param("id", conversationId)
			.query(AssistantStore::proposal).list()
			.forEach(p -> {
				String state = "DONE".equals(p.status()) ? ("BOOKING".equals(p.kind()) ? "booked" : "cancelled")
						: p.expiresAt().isBefore(Instant.now()) ? "expired" : "open";
				Map<String, Object> m = new HashMap<>();
				m.put("state", state);
				m.put("ref", p.ref());
				m.put("expiresAt", p.expiresAt());
				out.put(p.id(), m);
			});
		return out;
	}

	// ── FAQ and unanswered questions ─────────────────────────────────────────

	List<Faq> faq() {
		return jdbc.sql("SELECT * FROM assistant_faq ORDER BY sort, updated_at").query((rs, i) -> new Faq(rs.getObject("id", UUID.class),
				rs.getString("question_en"), rs.getString("answer_en"), rs.getString("question_fr"), rs.getString("answer_fr"),
				rs.getInt("sort"), rs.getString("updated_by"), instant(rs, "updated_at"))).list();
	}

	Optional<Faq> faq(UUID id) {
		return faq().stream().filter(f -> f.id().equals(id)).findFirst();
	}

	void saveFaq(Faq f, boolean insert) {
		String sql = insert
				? """
						INSERT INTO assistant_faq (id, question_en, answer_en, question_fr, answer_fr, sort, updated_by, updated_at)
						VALUES (:id, :qe, :ae, :qf, :af, :sort, :by, now())"""
				: """
						UPDATE assistant_faq SET question_en = :qe, answer_en = :ae, question_fr = :qf, answer_fr = :af, sort = :sort,
						updated_by = :by, updated_at = now() WHERE id = :id""";
		jdbc.sql(sql).param("id", f.id()).param("qe", f.questionEn()).param("ae", f.answerEn()).param("qf", f.questionFr())
			.param("af", f.answerFr()).param("sort", f.sort()).param("by", f.updatedBy()).update();
	}

	int nextFaqSort() {
		return jdbc.sql("SELECT coalesce(max(sort), 0) + 1 FROM assistant_faq").query(Integer.class).single();
	}

	void deleteFaq(UUID id) {
		jdbc.sql("DELETE FROM assistant_faq WHERE id = :id").param("id", id).update();
	}

	void addUnanswered(UUID conversationId, String question, String lang) {
		jdbc.sql("INSERT INTO assistant_unanswered (id, conversation_id, question, lang) VALUES (:id, :conv, :q, :lang)")
			.param("id", UUID.randomUUID()).param("conv", conversationId).param("q", question).param("lang", lang.toUpperCase()).update();
	}

	List<Unanswered> unanswered() {
		return jdbc.sql("SELECT * FROM assistant_unanswered WHERE resolved_at IS NULL ORDER BY at DESC LIMIT 100")
			.query((rs, i) -> new Unanswered(rs.getObject("id", UUID.class), rs.getObject("conversation_id", UUID.class),
					rs.getString("question"), rs.getString("lang").toLowerCase(), instant(rs, "at")))
			.list();
	}

	boolean resolveUnanswered(UUID id, String by) {
		return jdbc.sql("UPDATE assistant_unanswered SET resolved_at = now(), resolved_by = :by WHERE id = :id AND resolved_at IS NULL")
			.param("id", id).param("by", by).update() == 1;
	}

	// ── Stats ────────────────────────────────────────────────────────────────

	record Totals(int conversations, int escalated, int aiReplies, int up, int down, long inputTokens, long outputTokens, long cacheRead) {
	}

	Totals totals(Instant since) {
		return jdbc.sql("""
				SELECT
				  (SELECT count(*) FROM assistant_conversation WHERE audience <> 'STAFF' AND created_at >= :since) AS conversations,
				  (SELECT count(*) FROM assistant_conversation WHERE audience <> 'STAFF' AND escalated_at >= :since) AS escalated,
				  count(*) FILTER (WHERE m.author = 'AI') AS ai,
				  count(*) FILTER (WHERE m.rating = 1) AS up,
				  count(*) FILTER (WHERE m.rating = -1) AS down,
				  coalesce(sum(m.input_tokens), 0) AS input, coalesce(sum(m.output_tokens), 0) AS output,
				  coalesce(sum(m.cache_read_tokens), 0) AS cache_read
				FROM assistant_message m WHERE m.at >= :since""")
			.param("since", Timestamp.from(since))
			.query((rs, i) -> new Totals(rs.getInt("conversations"), rs.getInt("escalated"), rs.getInt("ai"), rs.getInt("up"),
					rs.getInt("down"), rs.getLong("input"), rs.getLong("output"), rs.getLong("cache_read")))
			.single();
	}

	/** Guest and visitor conversations per topic since then, most asked first. */
	List<Map<String, Object>> topics(Instant since) {
		return jdbc.sql("""
				SELECT coalesce(topic, 'other') AS topic, count(*) AS n FROM assistant_conversation
				WHERE audience <> 'STAFF' AND created_at >= :since GROUP BY 1 ORDER BY 2 DESC""")
			.param("since", Timestamp.from(since))
			.query((rs, i) -> Map.<String, Object>of("topic", rs.getString("topic"), "count", rs.getInt("n")))
			.list();
	}

	// ── Mapping ──────────────────────────────────────────────────────────────

	private static Conversation conversation(ResultSet rs, int i) throws SQLException {
		return new Conversation(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("visitor_key_hash"),
				rs.getObject("guest_id", UUID.class), Audience.valueOf(rs.getString("audience")), rs.getString("lang").toLowerCase(),
				ChatStatus.valueOf(rs.getString("status")), rs.getString("topic"), rs.getObject("assigned_to", UUID.class),
				rs.getString("assigned_name"), rs.getString("escalation_reason"), instant(rs, "escalated_at"), instant(rs, "created_at"),
				instant(rs, "updated_at"));
	}

	private static Message message(ResultSet rs, int i) throws SQLException {
		int r = rs.getInt("rating");
		Integer rating = rs.wasNull() ? null : r;
		return new Message(rs.getObject("id", UUID.class), rs.getLong("seq"), rs.getObject("conversation_id", UUID.class),
				rs.getString("author"), rs.getString("text"), rs.getString("claude"), rs.getString("cards"), rs.getString("tools"),
				rs.getString("staff_name"), rating, instant(rs, "at"));
	}

	private static Proposal proposal(ResultSet rs, int i) throws SQLException {
		return new Proposal(rs.getObject("id", UUID.class), rs.getObject("conversation_id", UUID.class), rs.getObject("user_id", UUID.class),
				rs.getString("kind"), rs.getString("payload"), rs.getString("status"), rs.getString("ref"), instant(rs, "expires_at"));
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		Timestamp t = rs.getTimestamp(column);
		return t == null ? null : t.toInstant();
	}
}
