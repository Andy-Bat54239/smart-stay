package ga.lephilo.smartstay.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import ga.lephilo.smartstay.ApiTestSupport;

/** V24 on a database that already holds SMS and WhatsApp preferences and messages (in a schema of its own). */
class EmailOnlyMigrationTest extends ApiTestSupport {

	private static final String S = "before_v24";

	@Autowired
	DataSource dataSource;
	@Autowired
	JdbcClient jdbc;

	private void migrate(String version) {
		Flyway.configure().dataSource(dataSource).schemas(S).defaultSchema(S).target(version).load().migrate();
	}

	private UUID guest(String name) {
		return jdbc.sql("INSERT INTO " + S + ".guest (name) VALUES (?) RETURNING id").param(name).query(UUID.class).single();
	}

	private void pref(UUID guest, String category, boolean email, boolean sms) {
		jdbc.sql("INSERT INTO " + S + ".contact_pref (guest_id, category, channel, enabled) VALUES (?, ?, 'EMAIL', ?), (?, ?, 'SMS', ?)")
			.params(guest, category, email, guest, category, sms).update();
	}

	private Boolean now(UUID guest, String category) {
		return jdbc.sql("SELECT enabled FROM " + S + ".contact_pref WHERE guest_id = ? AND category = ?").params(guest, category)
			.query(Boolean.class).single();
	}

	@AfterEach
	void drop() {
		jdbc.sql("DROP SCHEMA IF EXISTS " + S + " CASCADE").update();
	}

	@Test
	void earlierAnswersCarryOverToEmailAndTheHistoryIsKept() {
		migrate("23");
		UUID bySms = guest("Reminders by SMS");
		pref(bySms, "REMINDERS", false, true);
		pref(bySms, "PROMOS", false, true);
		UUID none = guest("No reminders");
		pref(none, "REMINDERS", false, false);
		jdbc.sql("INSERT INTO " + S + ".outbound_message (channel, recipient, template, lang, status, provider) VALUES ('SMS', '+241 07', 'LOGIN_CODE', 'FR', 'SENT', 'log')")
			.update();

		migrate("24");

		assertThat(now(bySms, "REMINDERS")).isTrue();
		assertThat(now(bySms, "PROMOS")).as("no consent to offers by email").isFalse();
		assertThat(now(none, "REMINDERS")).isFalse();
		assertThat(jdbc.sql("SELECT count(*) FROM " + S + ".outbound_message").query(Integer.class).single()).isEqualTo(1);
	}
}
