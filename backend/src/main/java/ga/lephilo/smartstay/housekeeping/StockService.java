package ga.lephilo.smartstay.housekeeping;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.auth.SessionUser;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.events.Live;
import ga.lephilo.smartstay.events.Topic;
import ga.lephilo.smartstay.notifications.NoticeKind;
import ga.lephilo.smartstay.notifications.NoticeService;

/**
 * Linen and supplies. Quantities only change through movements (restock, use, count correction).
 * Daily use is the average of the last 14 days of recorded use once an item has a week of it, and
 * the configured figure before that. Falling under {@value #LOW_DAYS} days left tells housekeeping.
 */
@Service
public class StockService {

	/** Frontend {@code StockItem}, plus {@code daysLeft} (null when nothing is used). */
	public record StockDto(UUID id, String en, String fr, int qty, int par, String unit, double usePerDay, Integer daysLeft) {
	}

	static final int LOW_DAYS = 3;
	private static final int WINDOW_DAYS = 14;
	private static final int MIN_HISTORY_DAYS = 7;

	private final StockItemRepository items;
	private final StockMovementRepository movements;
	private final AuditService audit;
	private final NoticeService notices;
	private final Live live;

	public StockService(StockItemRepository items, StockMovementRepository movements, AuditService audit, NoticeService notices, Live live) {
		this.items = items;
		this.movements = movements;
		this.audit = audit;
		this.notices = notices;
		this.live = live;
	}

	@Transactional(readOnly = true)
	public List<StockDto> list() {
		Map<UUID, Integer> used = usedInWindow();
		return items.findAllByOrderByPositionAscEnAsc().stream().map(i -> toDto(i, used)).toList();
	}

	@Transactional
	public StockDto create(String en, String fr, String unit, int qty, int par, double usePerDay) {
		if (par <= 0 || qty < 0 || usePerDay < 0) {
			throw ApiException.badRequest("validation", "Quantities must be positive");
		}
		int position = items.findAll().stream().mapToInt(StockItem::getPosition).max().orElse(0) + 1;
		StockItem item = items.save(new StockItem(en.strip(), fr == null || fr.isBlank() ? en.strip() : fr.strip(), unit.strip(), qty, par,
				BigDecimal.valueOf(usePerDay), position));
		audit.record(AuditCat.SETTINGS, "stock.create", item.getId().toString(),
				new Text("Added stock item " + item.getEn() + " (" + qty + " " + unit + ")", "Article ajouté au stock : " + item.getFr() + " (" + qty + " " + unit + ")"),
				null);
		live.changed(Topic.STOCK);
		return toDto(item, usedInWindow());
	}

	/** A delivery ({@code restock}, delta &gt; 0), use (delta &lt; 0) or a count correction ({@code adjust}). */
	@Transactional
	public StockDto move(UUID id, int delta, MoveReason reason) {
		SessionUser me = CurrentUser.require();
		StockItem item = items.findById(id).orElseThrow(() -> ApiException.notFound("Stock item"));
		if (delta == 0 || reason == MoveReason.RESTOCK && delta < 0 || reason == MoveReason.USE && delta > 0) {
			throw ApiException.badRequest("invalid-quantity", "A restock adds, a use removes, and neither can be zero");
		}
		if (item.getQty() + delta < 0) {
			throw ApiException.conflict("not-enough-stock", "Only " + item.getQty() + " " + item.getUnit() + " of " + item.getEn() + " left");
		}
		Integer before = toDto(item, usedInWindow()).daysLeft();
		item.setQty(item.getQty() + delta);
		movements.saveAndFlush(new StockMovement(item.getId(), delta, reason, me.id(), me.name()));
		StockDto after = toDto(item, usedInWindow());

		String sign = delta > 0 ? "+" + delta : String.valueOf(delta);
		audit.record(AuditCat.ROOM, "stock." + reason.wire(), item.getId().toString(),
				new Text(item.getEn() + ": " + sign + " " + item.getUnit() + " (" + reason.wire() + ", now " + item.getQty() + ")",
						item.getFr() + " : " + sign + " " + item.getUnit() + " (" + reason.wire() + ", reste " + item.getQty() + ")"),
				null);
		if (after.daysLeft() != null && after.daysLeft() < LOW_DAYS && (before == null || before >= LOW_DAYS)) {
			notices.post(NoticeKind.HOUSEKEEPING, NoticeService.HOUSEKEEPING, false,
					"Low stock: " + item.getEn() + " (" + item.getQty() + " " + item.getUnit() + ", about " + after.daysLeft() + " days left)",
					"Stock bas : " + item.getFr() + " (" + item.getQty() + " " + item.getUnit() + ", environ " + after.daysLeft() + " jours)",
					"/housekeeping");
		}
		live.changed(Topic.STOCK);
		return after;
	}

	/** Units used per item over the last 14 days. */
	private Map<UUID, Integer> usedInWindow() {
		Instant from = Instant.now().minus(Duration.ofDays(WINDOW_DAYS));
		return movements.findByReasonAndAtGreaterThanEqual(MoveReason.USE, from).stream()
				.collect(Collectors.groupingBy(StockMovement::getItemId, Collectors.summingInt(m -> -m.getDelta())));
	}

	private StockDto toDto(StockItem i, Map<UUID, Integer> used) {
		double perDay = i.getUsePerDay().doubleValue();
		var first = movements.findFirstByItemIdAndReasonOrderByAtAsc(i.getId(), MoveReason.USE);
		if (first.isPresent()) {
			long age = Duration.between(first.get().getAt(), Instant.now()).toDays();
			if (age >= MIN_HISTORY_DAYS) {
				perDay = used.getOrDefault(i.getId(), 0) / (double) Math.min(WINDOW_DAYS, age);
			}
		}
		double rounded = BigDecimal.valueOf(perDay).setScale(1, RoundingMode.HALF_UP).doubleValue();
		Integer daysLeft = perDay <= 0 ? null : (int) Math.floor(i.getQty() / perDay);
		return new StockDto(i.getId(), i.getEn(), i.getFr(), i.getQty(), i.getPar(), i.getUnit(), rounded, daysLeft);
	}
}
