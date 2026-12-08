package ga.lephilo.smartstay.automations;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ga.lephilo.smartstay.messaging.Channel;

/** {@code auto_send}: each rule acts at most once per booking. */
@Repository
public class AutoSends {

	private final JdbcClient jdbc;

	public AutoSends(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Takes the rule's turn for this booking; false if it already had it. Part of the caller's transaction. */
	public boolean claim(RuleId rule, UUID reservationId) {
		return jdbc.sql("INSERT INTO auto_send (rule_id, reservation_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
			.params(rule.name(), reservationId).update() == 1;
	}

	/** The channel used, or null: the guest accepts none of the rule's channels. */
	public void used(RuleId rule, UUID reservationId, Channel channel) {
		jdbc.sql("UPDATE auto_send SET channel = ? WHERE rule_id = ? AND reservation_id = ?")
			.params(channel == null ? null : channel.name(), rule.name(), reservationId).update();
	}

	/** Bookings among these the rule already acted on. */
	public Set<UUID> done(RuleId rule, Collection<UUID> reservationIds) {
		if (reservationIds.isEmpty()) {
			return Set.of();
		}
		return new HashSet<>(jdbc.sql("SELECT reservation_id FROM auto_send WHERE rule_id = :rule AND reservation_id IN (:ids)")
			.param("rule", rule.name()).param("ids", reservationIds).query(UUID.class).list());
	}

	/** Messages actually sent per rule since {@code from}. */
	public Map<RuleId, Integer> sentSince(Instant from) {
		Map<RuleId, Integer> out = new EnumMap<>(RuleId.class);
		jdbc.sql("SELECT rule_id, count(*) FROM auto_send WHERE channel IS NOT NULL AND at >= ? GROUP BY rule_id")
			.params(Timestamp.from(from))
			.query((rs, n) -> out.put(RuleId.valueOf(rs.getString(1)), rs.getInt(2))).list();
		return out;
	}

	/** The channel a rule used for a booking: empty if it hasn't acted, null inside if no channel was accepted. */
	public java.util.Optional<String> channel(RuleId rule, UUID reservationId) {
		return jdbc.sql("SELECT coalesce(channel, '') FROM auto_send WHERE rule_id = ? AND reservation_id = ?")
			.params(rule.name(), reservationId).query(String.class).optional();
	}
}
