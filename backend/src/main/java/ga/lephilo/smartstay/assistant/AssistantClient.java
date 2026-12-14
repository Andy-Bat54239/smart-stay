package ga.lephilo.smartstay.assistant;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The assistant loop in the Python service ({@code POST /assistant/turn}). It streams events, one JSON object
 * per line: {@code text}, {@code tool}, {@code card}, {@code escalate}, {@code reset}, then {@code done} or
 * {@code error} (see {@code ai/assistant/loop.py}). Its tools call back into
 * {@link AssistantToolController} with {@link TurnRequest#toolToken()}.
 */
public interface AssistantClient {

	/** Runs one turn, handing each event to {@code onEvent}; throws {@link Unavailable} if the service can't be reached. */
	void turn(TurnRequest request, Consumer<Map<String, Object>> onEvent);

	/** Field names match the Python service's camelCase JSON. */
	record TurnRequest(String conversationId, String audience, String role, List<String> modules, String lang, String today,
			String firstName, List<FaqItem> faq, List<Map<String, Object>> history, String message, String toolToken) {
	}

	record FaqItem(String questionEn, String answerEn) {
	}

	class Unavailable extends RuntimeException {

		public Unavailable(String message, Throwable cause) {
			super(message, cause);
		}
	}
}
