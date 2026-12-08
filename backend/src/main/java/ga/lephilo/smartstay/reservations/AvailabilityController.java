package ga.lephilo.smartstay.reservations;

import java.time.LocalDate;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.pricing.AddOn;
import ga.lephilo.smartstay.pricing.AddOnPer;
import ga.lephilo.smartstay.pricing.AddOnRepository;
import ga.lephilo.smartstay.pricing.PricingService;
import ga.lephilo.smartstay.pricing.PricingService.Extra;
import ga.lephilo.smartstay.pricing.PricingService.Quote;
import ga.lephilo.smartstay.reservations.AvailabilityService.TypeAvailability;
import ga.lephilo.smartstay.rooms.RoomService.RoomDto;
import ga.lephilo.smartstay.rooms.RoomType;

/**
 * Availability and prices. {@code /api/availability}, {@code /api/add-ons} and {@code /api/quote} are
 * public: the landing page searches availability before anyone signs in.
 */
@RestController
public class AvailabilityController {

	public record AddOnDto(String id, String en, String fr, long price, AddOnPer per) {
	}

	private final AvailabilityService availability;
	private final AddOnRepository addOns;
	private final PricingService pricing;

	public AvailabilityController(AvailabilityService availability, AddOnRepository addOns, PricingService pricing) {
		this.availability = availability;
		this.addOns = addOns;
		this.pricing = pricing;
	}

	@GetMapping("/api/availability")
	public List<TypeAvailability> availability(@RequestParam LocalDate from, @RequestParam LocalDate to) {
		return availability.byType(from, to);
	}

	@GetMapping("/api/add-ons")
	public List<AddOnDto> addOns() {
		return addOns.findByActiveTrueOrderByPrice().stream().map(a -> new AddOnDto(a.getId(), a.getEn(), a.getFr(), a.getPrice(), a.getPer())).toList();
	}

	/** Price of a stay in a room type, before any discount. */
	@GetMapping("/api/quote")
	public Quote quote(@RequestParam RoomType roomType, @RequestParam LocalDate from, @RequestParam LocalDate to,
			@RequestParam(defaultValue = "1") int adults, @RequestParam(required = false) List<String> addOns) {
		if (adults < 1 || adults > 10) {
			throw ApiException.badRequest("invalid-adults", "Between 1 and 10 adults");
		}
		TypeAvailability type = availability.forType(roomType, from, to);
		List<Extra> extras = (addOns == null ? List.<String>of() : addOns.stream().distinct().toList()).stream()
				.map(id -> this.addOns.findById(id).filter(AddOn::isActive)
						.orElseThrow(() -> ApiException.badRequest("unknown-add-on", "Unknown add-on: " + id)))
				.map(a -> new Extra(a.getPrice(), a.getPer()))
				.toList();
		return pricing.quote(type.price(), (int) java.time.temporal.ChronoUnit.DAYS.between(from, to), adults, extras, 0);
	}

	/** Port of {@code availableRooms()}: rooms that can take a booking on all these nights. */
	@GetMapping("/api/rooms/free")
	@RequiresPermission(module = Module.ROOMS)
	public List<RoomDto> freeRooms(@RequestParam LocalDate from, @RequestParam LocalDate to) {
		return availability.freeRooms(from, to, null).stream().map(RoomDto::of).toList();
	}
}
