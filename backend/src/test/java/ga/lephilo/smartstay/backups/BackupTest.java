package ga.lephilo.smartstay.backups;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import jakarta.servlet.http.Cookie;

class BackupTest extends ApiTestSupport {

	/** 2026-12-11 09:00 hotel time (UTC+1). */
	static final Instant NOW = Instant.parse("2026-12-11T08:00:00Z");

	@Autowired
	BackupService backups;
	@Autowired
	JdbcClient jdbc;

	@TempDir
	Path dir;
	Cookie admin;

	@BeforeEach
	void setUp() throws Exception {
		backups.useFolder(dir);
		backups.useClock(Clock.fixed(NOW, ZoneOffset.UTC));
		jdbc.sql("DELETE FROM security_alert WHERE kind = 'BACKUP'").update();
		admin = session(user(Role.ADMIN, false));
	}

	@AfterEach
	void tearDown() {
		backups.useClock(null);
		jdbc.sql("DELETE FROM security_alert WHERE kind = 'BACKUP'").update();
	}

	/** status.json as backup.sh writes it: heartbeat and last success relative to NOW. */
	void status(long heartbeatAgoSec, long successAgoHours, boolean lastOk, String copy) throws Exception {
		String at = Instant.ofEpochSecond(NOW.getEpochSecond() - successAgoHours * 3600).atOffset(ZoneOffset.ofHours(1)).toString();
		String beat = NOW.minusSeconds(heartbeatAgoSec).atOffset(ZoneOffset.ofHours(1)).toString();
		Files.writeString(dir.resolve("status.json"), """
				{"heartbeat":"%s","schedule":"03:00","timezone":"Africa/Libreville","keepDaily":2,"keepWeekly":8,
				 "nextRun":"2026-12-12T03:00:00+01:00","busy":false,
				 "lastAttempt":{"at":"%s","ok":%s,"error":%s,"manual":false},
				 "lastSuccess":{"file":"smartstay-2026-12-11-0300.dump","at":"%s","bytes":328970},
				 "copy":%s}
				""".formatted(beat, at, lastOk, lastOk ? "null" : "\"pg_dump: connection refused\"", at, copy));
	}

	static final String NO_COPY = "{\"enabled\":false,\"dir\":null,\"ok\":null,\"error\":null}";

	void dump(String name, int hoursAgo) throws Exception {
		Path f = Files.writeString(dir.resolve(name), "x");
		Files.setLastModifiedTime(f, FileTime.from(NOW.minusSeconds(hoursAgo * 3600L)));
	}

	int code(MvcResult r) {
		return r.getResponse().getStatus();
	}

	long alerts() {
		return jdbc.sql("SELECT count(*) FROM security_alert WHERE kind = 'BACKUP'").query(Long.class).single();
	}

	@Test
	void overviewReadsTheStatusAndTheFiles() throws Exception {
		status(10, 6, true, NO_COPY);
		dump("smartstay-2026-12-11-0300.dump", 6);
		dump("smartstay-2026-12-10-0300.dump", 30);
		dump("smartstay-2026-12-09-1015-manual.dump", 46);
		dump("smartstay-2026-12-06-0300.dump", 120);
		dump("notes.txt", 1);

		MvcResult r = mvc.perform(get("/api/security/backups").cookie(admin)).andReturn();
		assertThat(code(r)).isEqualTo(200);
		assertThat((String) read(r, "$.state")).isEqualTo("ok");
		assertThat((Boolean) read(r, "$.running")).isTrue();
		assertThat((Integer) read(r, "$.lastSuccess.bytes")).isEqualTo(328970);
		assertThat((Integer) read(r, "$.files.length()")).isEqualTo(4);
		assertThat((String) read(r, "$.files[0].name")).isEqualTo("smartstay-2026-12-11-0300.dump");
		assertThat((String) read(r, "$.files[2].kind")).isEqualTo("manual");
		// keepDaily 2: the older ones are the weekly ones
		assertThat((Boolean) read(r, "$.files[1].weekly")).isFalse();
		assertThat((Boolean) read(r, "$.files[3].weekly")).isTrue();

		MvcResult s = mvc.perform(get("/api/security/status").cookie(admin)).andReturn();
		assertThat((String) read(s, "$.backups")).isEqualTo("ok");
		assertThat((Boolean) read(s, "$.backupsRunning")).isTrue();
	}

	@Test
	void statesAndRunning() throws Exception {
		assertThat(backups.overview().state()).isEqualTo("none");
		assertThat(backups.overview().running()).isFalse();

		status(300, 30, true, NO_COPY);
		assertThat(backups.overview().state()).isEqualTo("stale");
		assertThat(backups.overview().running()).isFalse();

		status(10, 30, false, NO_COPY);
		assertThat(backups.overview().state()).isEqualTo("failed");
		assertThat(backups.overview().lastAttempt().error()).isEqualTo("pg_dump: connection refused");

		status(10, 2, true, "{\"enabled\":true,\"dir\":\"/Volumes/Backup\",\"ok\":false,\"error\":\"Permission denied\"}");
		assertThat(backups.overview().state()).isEqualTo("failed");
		assertThat(backups.overview().copy().dir()).isEqualTo("/Volumes/Backup");
	}

	@Test
	void backUpNowWritesTheRequestOnceAndIsAudited() throws Exception {
		status(10, 6, true, NO_COPY);
		assertThat(code(mvc.perform(post("/api/security/backups/run").with(csrf()).cookie(admin)).andReturn())).isEqualTo(202);
		assertThat(dir.resolve(".request")).exists();
		assertThat(jdbc.sql("SELECT count(*) FROM audit_entry WHERE action = 'backup.run'").query(Long.class).single()).isPositive();

		MvcResult again = mvc.perform(post("/api/security/backups/run").with(csrf()).cookie(admin)).andReturn();
		assertThat(code(again)).isEqualTo(409);
		assertThat((String) read(again, "$.code")).isEqualTo("backup-in-progress");
		assertThat((Boolean) read(mvc.perform(get("/api/security/backups").cookie(admin)).andReturn(), "$.requested")).isTrue();
	}

	@Test
	void backUpNowIsRefusedWhenTheServiceIsntRunning() throws Exception {
		status(600, 6, true, NO_COPY);
		MvcResult r = mvc.perform(post("/api/security/backups/run").with(csrf()).cookie(admin)).andReturn();
		assertThat(code(r)).isEqualTo(409);
		assertThat((String) read(r, "$.code")).isEqualTo("backup-not-running");
		assertThat(dir.resolve(".request")).doesNotExist();
	}

	@Test
	void onlySecurityEditorsAct() throws Exception {
		status(10, 6, true, NO_COPY);
		Cookie manager = session(user(Role.MANAGER, false));
		assertThat(code(mvc.perform(get("/api/security/backups").cookie(manager)).andReturn())).isEqualTo(403);
		assertThat(code(mvc.perform(post("/api/security/backups/run").with(csrf()).cookie(manager)).andReturn())).isEqualTo(403);
	}

	@Test
	void alertsOncePerCauseAndDay() throws Exception {
		status(10, 6, true, NO_COPY);
		backups.check();
		assertThat(alerts()).isZero();

		status(10, 30, true, NO_COPY);
		backups.check();
		backups.check();
		assertThat(alerts()).isEqualTo(1);

		status(10, 2, true, "{\"enabled\":true,\"dir\":\"/Volumes/Backup\",\"ok\":false,\"error\":\"Permission denied\"}");
		backups.check();
		assertThat(alerts()).isEqualTo(2);
		assertThat(jdbc.sql("SELECT en FROM security_alert WHERE dedup_key LIKE 'backup:copy:%'").query(String.class).single())
			.contains("/Volumes/Backup").contains("Permission denied");

		Files.delete(dir.resolve("status.json"));
		backups.check();
		assertThat(jdbc.sql("SELECT count(*) FROM security_alert WHERE dedup_key LIKE 'backup:not-running:%'").query(Long.class).single()).isEqualTo(1);
	}
}
