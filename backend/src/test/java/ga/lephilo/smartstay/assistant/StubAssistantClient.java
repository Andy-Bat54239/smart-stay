package ga.lephilo.smartstay.assistant;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Stands in for the Python assistant in tests: records each turn and plays a script (a short reply by default). */
public class StubAssistantClient implements AssistantClient {

	public final List<TurnRequest> requests = new CopyOnWriteArrayList<>();
	public volatile boolean down;
	public volatile BiConsumer<TurnRequest, Consumer<Map<String, Object>>> script = StubAssistantClient::hello;

	public void reset() {
		requests.clear();
		down = false;
		script = StubAssistantClient::hello;
	}

	@Override
	public void turn(TurnRequest request, Consumer<Map<String, Object>> onEvent) {
		requests.add(request);
		if (down) {
			throw new Unavailable("stub is down", null);
		}
		script.accept(request, onEvent);
	}

	static void hello(TurnRequest req, Consumer<Map<String, Object>> onEvent) {
		onEvent.accept(Map.of("type", "text", "text", "Bonjour !"));
		onEvent.accept(done("Bonjour !", List.of()));
	}

	public static Map<String, Object> done(String text, List<String> tools) {
		return Map.of("type", "done", "text", text, "tools", tools, "cards", List.of(), "model", "claude-opus-5-5",
				"messages", List.of(Map.of("role", "assistant", "content", List.of(Map.of("type", "text", "text", text)))),
				"usage", Map.of("input", 120, "output", 15, "cacheRead", 100, "cacheWrite", 0));
	}
}
