package ga.lephilo.smartstay.forecasting;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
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
import ga.lephilo.smartstay.forecasting.ForecastService.DecisionRequest;
import ga.lephilo.smartstay.forecasting.ForecastService.EventRequest;
import ga.lephilo.smartstay.forecasting.ForecastService.EventView;
import ga.lephilo.smartstay.forecasting.ForecastService.View;

/** The occupancy forecast: anyone who can view forecasting reads it; editors add events, decide on prices and refresh. */
@RestController
@RequestMapping("/api/forecast")
@RequiresPermission(module = Module.FORECASTING)
public class ForecastController {

	private final ForecastService forecast;

	public ForecastController(ForecastService forecast) {
		this.forecast = forecast;
	}

	/** The next {@code days} nights (7, 30 or 90; at most the horizon). */
	@GetMapping
	public View view(@RequestParam(defaultValue = "90") int days) {
		return forecast.view(days);
	}

	/** Runs the model now; 503 {@code forecast-unavailable} when the service can't be reached. */
	@PostMapping("/refresh")
	@RequiresPermission(module = Module.FORECASTING, level = Perm.EDIT)
	public View refresh() {
		forecast.refreshNow();
		return forecast.view(90);
	}

	@PostMapping("/events")
	@ResponseStatus(HttpStatus.CREATED)
	@RequiresPermission(module = Module.FORECASTING, level = Perm.EDIT)
	public EventView addEvent(@RequestBody EventRequest req) {
		return forecast.addEvent(req);
	}

	@DeleteMapping("/events/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@RequiresPermission(module = Module.FORECASTING, level = Perm.EDIT)
	public void deleteEvent(@PathVariable UUID id) {
		forecast.deleteEvent(id);
	}

	/** Accept or dismiss a price suggestion (recorded and audited; prices don't change). */
	@PostMapping("/recommendations")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@RequiresPermission(module = Module.FORECASTING, level = Perm.EDIT)
	public void decide(@RequestBody DecisionRequest req) {
		forecast.decide(req);
	}
}
