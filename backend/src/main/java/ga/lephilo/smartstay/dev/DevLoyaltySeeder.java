package ga.lephilo.smartstay.dev;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The demo guests get their points balance from the other seeders; this gives each one an "opening" entry for
 * what their points history doesn't explain yet, so the history always adds up to the balance. Idempotent.
 */
@Component
@Profile("dev")
@Order(7)
public class DevLoyaltySeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevLoyaltySeeder.class);

	private final JdbcTemplate jdbc;

	public DevLoyaltySeeder(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void run(ApplicationArguments args) {
		int n = jdbc.update("""
				INSERT INTO loyalty_entry (guest_id, points, kind, note)
				SELECT g.id, g.loyalty - coalesce(e.total, 0), 'OPENING', 'Balance before the points history'
				FROM guest g LEFT JOIN (SELECT guest_id, sum(points) AS total FROM loyalty_entry GROUP BY guest_id) e ON e.guest_id = g.id
				WHERE g.loyalty <> coalesce(e.total, 0)""");
		if (n > 0) {
			log.info("Dev seed: opening points entries for {} guest(s)", n);
		}
	}
}
