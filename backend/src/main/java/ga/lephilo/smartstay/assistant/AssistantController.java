package ga.lephilo.smartstay.assistant;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.assistant.AssistantService.ConversationDto;
import ga.lephilo.smartstay.assistant.AssistantService.FaqDto;
import ga.lephilo.smartstay.assistant.AssistantService.FaqRequest;
import ga.lephilo.smartstay.assistant.AssistantService.Started;
import ga.lephilo.smartstay.assistant.AssistantService.Stats;

/**
 * The chat with Philo. Visitors (not signed in) may start a conversation and then prove it is theirs with the
 * key they got ({@code X-Visitor-Key}); signed-in people own theirs. The inbox, FAQ and stats are for staff.
 */
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {

	public static final String VISITOR_KEY = "X-Visitor-Key";

	public record StartRequest(String lang) {
	}

	public record SendRequest(String text, String lang) {
	}

	public record EscalateRequest(String reason) {
	}

	public record RatingRequest(Integer value) {
	}

	public record ReplyRequest(String text) {
	}

	private final AssistantService assistant;

	public AssistantController(AssistantService assistant) {
		this.assistant = assistant;
	}

	@PostMapping("/conversations")
	public Started start(@RequestBody(required = false) StartRequest req) {
		return assistant.start(req == null ? null : req.lang());
	}

	@GetMapping("/conversations/current")
	public ResponseEntity<ConversationDto> current() {
		ConversationDto c = assistant.current();
		return c == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(c);
	}

	@GetMapping("/conversations/{id}")
	public ConversationDto get(@PathVariable UUID id, @RequestHeader(name = VISITOR_KEY, required = false) String key) {
		return assistant.get(id, key);
	}

	@PostMapping(path = "/conversations/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter send(@PathVariable UUID id, @RequestHeader(name = VISITOR_KEY, required = false) String key,
			@RequestBody SendRequest req) {
		return assistant.send(id, key, req.text(), req.lang());
	}

	@PostMapping("/conversations/{id}/escalate")
	public ConversationDto escalate(@PathVariable UUID id, @RequestHeader(name = VISITOR_KEY, required = false) String key,
			@RequestBody(required = false) EscalateRequest req) {
		return assistant.escalate(id, key, req == null ? null : req.reason());
	}

	@PostMapping("/messages/{id}/rating")
	public ResponseEntity<Void> rate(@PathVariable UUID id, @RequestHeader(name = VISITOR_KEY, required = false) String key,
			@RequestBody RatingRequest req) {
		assistant.rate(id, key, req.value());
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/proposals/{id}/confirm")
	@RequiresPermission(module = Module.ASSISTANT)
	public Map<String, Object> confirm(@PathVariable UUID id) {
		return assistant.confirm(id);
	}

	// ── Staff ────────────────────────────────────────────────────────────────

	@GetMapping("/inbox")
	@RequiresPermission(module = Module.ASSISTANT)
	public List<AssistantStore.InboxRow> inbox() {
		return assistant.inbox();
	}

	@PostMapping("/conversations/{id}/take")
	@RequiresPermission(module = Module.ASSISTANT, level = Perm.EDIT)
	public ConversationDto take(@PathVariable UUID id) {
		return assistant.take(id);
	}

	@PostMapping("/conversations/{id}/reply")
	@RequiresPermission(module = Module.ASSISTANT, level = Perm.EDIT)
	public ConversationDto reply(@PathVariable UUID id, @RequestBody ReplyRequest req) {
		return assistant.reply(id, req.text());
	}

	@PostMapping("/conversations/{id}/release")
	@RequiresPermission(module = Module.ASSISTANT, level = Perm.EDIT)
	public ConversationDto release(@PathVariable UUID id) {
		return assistant.release(id);
	}

	@PostMapping("/conversations/{id}/close")
	@RequiresPermission(module = Module.ASSISTANT, level = Perm.EDIT)
	public ConversationDto close(@PathVariable UUID id) {
		return assistant.close(id);
	}

	@GetMapping("/faq")
	@RequiresPermission(module = Module.ASSISTANT)
	public List<FaqDto> faq() {
		return assistant.faq();
	}

	@PostMapping("/faq")
	@RequiresPermission(module = Module.ASSISTANT, level = Perm.EDIT)
	public FaqDto addFaq(@RequestBody FaqRequest req) {
		return assistant.addFaq(req);
	}

	@PatchMapping("/faq/{id}")
	@RequiresPermission(module = Module.ASSISTANT, level = Perm.EDIT)
	public FaqDto updateFaq(@PathVariable UUID id, @RequestBody FaqRequest req) {
		return assistant.updateFaq(id, req);
	}

	@DeleteMapping("/faq/{id}")
	@RequiresPermission(module = Module.ASSISTANT, level = Perm.EDIT)
	public ResponseEntity<Void> deleteFaq(@PathVariable UUID id) {
		assistant.deleteFaq(id);
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/unanswered")
	@RequiresPermission(module = Module.ASSISTANT)
	public List<AssistantStore.Unanswered> unanswered() {
		return assistant.unanswered();
	}

	@PostMapping("/unanswered/{id}/resolve")
	@RequiresPermission(module = Module.ASSISTANT, level = Perm.EDIT)
	public ResponseEntity<Void> resolve(@PathVariable UUID id) {
		assistant.resolveUnanswered(id);
		return ResponseEntity.noContent().build();
	}

	@GetMapping("/stats")
	@RequiresPermission(module = Module.ASSISTANT)
	public Stats stats(@RequestParam(defaultValue = "7") int days) {
		return assistant.stats(days);
	}
}
