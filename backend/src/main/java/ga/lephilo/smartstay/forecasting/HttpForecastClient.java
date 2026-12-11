package ga.lephilo.smartstay.forecasting;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Calls the Python service over HTTP (JSON in, JSON out). */
@Component
class HttpForecastClient implements ForecastClient {

	private final AiProperties props;
	private final JsonMapper json;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

	HttpForecastClient(AiProperties props, JsonMapper json) {
		this.props = props;
		this.json = json;
	}

	@Override
	public Response forecast(Request request) {
		try {
			HttpRequest req = HttpRequest.newBuilder(props.url().resolve("/forecast"))
				.timeout(props.timeout())
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request)))
				.build();
			HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
			if (res.statusCode() != 200) {
				throw new Unavailable("Forecast service answered " + res.statusCode() + ": " + abbreviate(res.body()), null);
			}
			return json.readValue(res.body(), Response.class);
		}
		catch (IOException | JacksonException ex) {
			throw new Unavailable("Forecast service unreachable at " + props.url() + " (" + ex.getClass().getSimpleName() + ")", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new Unavailable("Interrupted while waiting for the forecast service", ex);
		}
	}

	private static String abbreviate(String body) {
		return body == null ? "" : body.length() > 300 ? body.substring(0, 300) + "…" : body;
	}
}
