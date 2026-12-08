package ga.lephilo.smartstay.meta;

import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public endpoint the frontend uses to check that the API is reachable. */
@RestController
public class MetaController {

	public record Meta(String name, String version, Instant time) {}

	private final String version;

	public MetaController(@Value("${smartstay.version:dev}") String version) {
		this.version = version;
	}

	@GetMapping("/api/meta")
	public Meta meta() {
		return new Meta("SmartStay API", version, Instant.now());
	}
}
