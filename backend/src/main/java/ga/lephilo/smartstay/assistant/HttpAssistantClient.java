package ga.lephilo.smartstay.assistant;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import ga.lephilo.smartstay.forecasting.AiProperties;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Calls the Python service and reads its NDJSON stream line by line, as it comes. */
@Component
class HttpAssistantClient implements AssistantClient {

	private static final TypeReference<Map<String, Object>> EVENT = new TypeReference<>() {
	};

	private final AiProperties ai;
	private final AssistantProperties props;
	private final JsonMapper json;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

	HttpAssistantClient(AiProperties ai, AssistantProperties props, JsonMapper json) {
		this.ai = ai;
		this.props = props;
		this.json = json;
	}

	@Override
	public void turn(TurnRequest request, Consumer<Map<String, Object>> onEvent) {
		try {
			HttpRequest req = HttpRequest.newBuilder(ai.url().resolve("/assistant/turn"))
				.timeout(props.turnTimeout())
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(request)))
				.build();
			HttpResponse<Stream<String>> res = http.send(req, HttpResponse.BodyHandlers.ofLines());
			try (Stream<String> lines = res.body()) {
				if (res.statusCode() != 200) {
					throw new Unavailable("Assistant service answered " + res.statusCode(), null);
				}
				Iterator<String> it = lines.iterator();
				while (it.hasNext()) {
					String line = it.next();
					if (!line.isBlank()) {
						onEvent.accept(json.readValue(line, EVENT));
					}
				}
			}
		}
		catch (IOException | JacksonException | java.io.UncheckedIOException ex) {
			throw new Unavailable("Assistant service unreachable at " + ai.url() + " (" + ex.getClass().getSimpleName() + ")", ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new Unavailable("Interrupted while waiting for the assistant", ex);
		}
	}
}
