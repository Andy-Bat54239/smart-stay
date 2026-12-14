package ga.lephilo.smartstay;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.postgresql.PostgreSQLContainer;

import ga.lephilo.smartstay.assistant.StubAssistantClient;
import ga.lephilo.smartstay.forecasting.StubForecastClient;

/** Real PostgreSQL 18 for integration tests (needs Docker running), and stubs in place of the Python forecasting and assistant services. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgres() {
		return new PostgreSQLContainer("postgres:18");
	}

	@Bean
	@Primary
	StubForecastClient forecastClient() {
		return new StubForecastClient();
	}

	@Bean
	@Primary
	StubAssistantClient assistantClient() {
		return new StubAssistantClient();
	}
}
