package ga.lephilo.smartstay.housekeeping;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.Perm;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.housekeeping.StockService.StockDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/stock")
@RequiresPermission(module = Module.HOUSEKEEPING)
public class StockController {

	public record NewStockItem(@NotBlank @Size(max = 80) String en, @Size(max = 80) String fr, @NotBlank @Size(max = 20) String unit,
			@NotNull Integer qty, @NotNull Integer par, @NotNull Double usePerDay) {
	}

	public record Movement(@NotNull Integer delta, @NotNull MoveReason reason) {
	}

	private final StockService stock;

	public StockController(StockService stock) {
		this.stock = stock;
	}

	@GetMapping
	public List<StockDto> list() {
		return stock.list();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.HOUSEKEEPING, level = Perm.EDIT)
	public StockDto create(@Valid @RequestBody NewStockItem body) {
		return stock.create(body.en(), body.fr(), body.unit(), body.qty(), body.par(), body.usePerDay());
	}

	@PostMapping("/{id}/movements")
	@RequiresPermission(module = Module.HOUSEKEEPING, level = Perm.EDIT)
	public StockDto move(@PathVariable UUID id, @Valid @RequestBody Movement body) {
		return stock.move(id, body.delta(), body.reason());
	}
}
