package ga.lephilo.smartstay.dev;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.security.SecuritySettingsService;

/** Local work keeps 8-hour sessions (the default is 30 minutes) until someone changes the setting on the Security page. */
@Component
@Profile("dev")
@Order(8)
public class DevSecuritySeeder implements ApplicationRunner {

	private final JdbcTemplate jdbc;
	private final SecuritySettingsService settings;

	public DevSecuritySeeder(JdbcTemplate jdbc, SecuritySettingsService settings) {
		this.jdbc = jdbc;
		this.settings = settings;
	}

	@Override
	public void run(ApplicationArguments args) {
		if (jdbc.update("UPDATE security_setting SET session_timeout_min = 480 WHERE updated_at IS NULL AND session_timeout_min <> 480") > 0) {
			settings.refresh();
		}
	}
}
