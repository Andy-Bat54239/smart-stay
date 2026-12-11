package ga.lephilo.smartstay.security;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.common.DataCipher;

/** Encrypts guest ID numbers stored in plain text before encryption existed. Runs at startup; does nothing the second time. */
@Component
@Order(0)
public class IdNumberEncryptor implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(IdNumberEncryptor.class);

	private final JdbcClient jdbc;
	private final DataCipher cipher;

	public IdNumberEncryptor(JdbcClient jdbc, DataCipher cipher) {
		this.jdbc = jdbc;
		this.cipher = cipher;
	}

	@Override
	public void run(ApplicationArguments args) {
		int n = encryptPlain();
		if (n > 0) {
			log.info("Encrypted {} guest ID number(s) stored in plain text", n);
		}
	}

	public int encryptPlain() {
		record Row(UUID id, String value) {
		}
		List<Row> rows = jdbc.sql("SELECT id, id_number FROM guest WHERE id_number IS NOT NULL AND id_number NOT LIKE 'v1:%'")
			.query((rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getString(2))).list();
		rows.forEach(r -> jdbc.sql("UPDATE guest SET id_number = ? WHERE id = ?").params(cipher.encrypt(r.value()), r.id()).update());
		return rows.size();
	}
}
