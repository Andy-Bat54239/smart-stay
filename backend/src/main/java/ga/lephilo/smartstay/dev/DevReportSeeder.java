package ga.lephilo.smartstay.dev;

import java.sql.Timestamp;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.reports.Frequency;

/** The demo's scheduled reports (dev profile, once): they reach Mailpit at their times. */
@Component
@Profile("dev")
@Order(6)
public class DevReportSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevReportSeeder.class);

	private record Demo(String name, String report, Frequency frequency, LocalTime at, String format, String email) {
	}

	private static final List<Demo> DEMO = List.of(
			new Demo("Daily arrivals & departures", "ARRIVALS", Frequency.DAILY, LocalTime.of(6, 30), "PDF", "sophie@lephilo.ga"),
			new Demo("Weekly performance", "PERFORMANCE", Frequency.WEEKLY, LocalTime.of(8, 0), "PDF", "sophie@lephilo.ga"),
			new Demo("Monthly revenue", "REVENUE", Frequency.MONTHLY, LocalTime.of(7, 0), "XLSX", "pierre@lephilo.ga"));

	private final JdbcTemplate jdbc;
	private final AppUserRepository users;
	private final HotelClock clock;

	public DevReportSeeder(JdbcTemplate jdbc, AppUserRepository users, HotelClock clock) {
		this.jdbc = jdbc;
		this.users = users;
		this.clock = clock;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		Integer count = jdbc.queryForObject("select count(*) from report_schedule", Integer.class);
		AppUser manager = users.findByEmail("sophie@lephilo.ga").orElse(null);
		if (count == null || count > 0 || manager == null) {
			return;
		}
		ZonedDateTime now = ZonedDateTime.now(clock.zone());
		for (Demo d : DEMO) {
			AppUser to = users.findByEmail(d.email()).orElse(null);
			if (to == null) {
				continue;
			}
			UUID id = UUID.randomUUID();
			jdbc.update("""
					insert into report_schedule (id, name, report, frequency, send_at, format, next_run_at, created_by, created_by_name)
					values (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
					id, d.name(), d.report(), d.frequency().name(), d.at(), d.format(),
					Timestamp.from(d.frequency().nextAfter(now, d.at()).toInstant()), manager.getId(), manager.getName());
			jdbc.update("insert into report_recipient (schedule_id, user_id) values (?, ?)", id, to.getId());
		}
		log.info("Dev data: {} scheduled reports", DEMO.size());
	}
}
