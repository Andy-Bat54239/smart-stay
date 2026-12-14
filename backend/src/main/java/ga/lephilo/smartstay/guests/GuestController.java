package ga.lephilo.smartstay.guests;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.common.PageOf;
import ga.lephilo.smartstay.guests.GuestDtos.BlacklistRequest;
import ga.lephilo.smartstay.guests.GuestDtos.GuestDto;
import ga.lephilo.smartstay.guests.GuestDtos.GuestPatch;
import ga.lephilo.smartstay.guests.GuestDtos.NewGuest;
import ga.lephilo.smartstay.guests.GuestDtos.RevealedId;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/guests")
@RequiresPermission(module = Module.GUESTS)
public class GuestController {

	private final GuestService guests;

	public GuestController(GuestService guests) {
		this.guests = guests;
	}

	/** Search; {@code scope=current}: only the guests the frontend keeps in its store ({@link GuestService#current}). */
	@GetMapping
	public List<GuestDto> search(@RequestParam(required = false) String q, @RequestParam(required = false) String nationality,
			@RequestParam(required = false) Boolean vip, @RequestParam(required = false) Boolean blacklisted,
			@RequestParam(required = false) String scope, @RequestParam(required = false) Integer limit) {
		if ("current".equals(scope)) {
			return guests.current();
		}
		return guests.search(q, nationality, vip, blacklisted, limit);
	}

	/** The directory one page at a time, with each guest's spend, nights and next/last stay. */
	@GetMapping("/page")
	public PageOf<GuestService.GuestRow> page(@RequestParam(required = false) String q, @RequestParam(required = false) String nationality,
			@RequestParam(defaultValue = "all") String filter, @RequestParam(defaultValue = "spent") String sort,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "" + PageOf.DEFAULT_SIZE) int size) {
		return guests.page(q, nationality, filter, sort, page, size);
	}

	/** Directory-wide figures: guests, in house now, repeat guests, loyalty points held. */
	@GetMapping("/summary")
	public GuestService.Summary summary() {
		return guests.summary();
	}

	/** One guest with their spend, nights and next/last stay (the profile). */
	@GetMapping("/{id}/row")
	public GuestService.GuestRow row(@PathVariable UUID id) {
		return guests.row(id);
	}

	@GetMapping("/nationalities")
	public List<String> nationalities() {
		return guests.nationalities();
	}

	@GetMapping("/{id}")
	public GuestDto get(@PathVariable UUID id) {
		return guests.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.GUESTS, level = Perm.EDIT)
	public GuestDto create(@Valid @RequestBody NewGuest body) {
		return guests.create(body);
	}

	@PatchMapping("/{id}")
	@RequiresPermission(module = Module.GUESTS, level = Perm.EDIT)
	public GuestDto update(@PathVariable UUID id, @Valid @RequestBody GuestPatch body) {
		return guests.update(id, body);
	}

	@PostMapping("/{id}/blacklist")
	@RequiresPermission(module = Module.GUESTS, level = Perm.EDIT)
	public GuestDto blacklist(@PathVariable UUID id, @Valid @RequestBody BlacklistRequest body) {
		return guests.blacklist(id, body.reason());
	}

	@DeleteMapping("/{id}/blacklist")
	@RequiresPermission(module = Module.GUESTS, level = Perm.EDIT)
	public GuestDto unblacklist(@PathVariable UUID id) {
		return guests.unblacklist(id);
	}

	@PostMapping("/{id}/reveal-id")
	@RequiresPermission(module = Module.GUESTS, level = Perm.EDIT)
	public RevealedId revealId(@PathVariable UUID id) {
		return guests.revealId(id);
	}

	@GetMapping("/export.csv")
	public ResponseEntity<byte[]> export() {
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"guests-export.csv\"")
				.contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
				.body(guests.exportCsv());
	}
}
