package ga.lephilo.smartstay.forecasting;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Where the Python AI service runs ({@code docker compose} service "ai").
 *
 * @param url      its base URL
 * @param timeout  how long a forecast may take
 */
@ConfigurationProperties("smartstay.ai")
public record AiProperties(@DefaultValue("http://localhost:8090") URI url, @DefaultValue("20s") Duration timeout) {
}
