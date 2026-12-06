package ga.lephilo.smartstay.activity;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.access.Module;
import ga.lephilo.smartstay.access.RequiresPermission;
import ga.lephilo.smartstay.auth.CurrentUser;
import ga.lephilo.smartstay.common.ApiException;
import org.springframework.http.HttpStatus;

@RestController
public class ActivityController {

	private final ActivityService activity;

	public ActivityController(ActivityService activity) {
		this.activity = activity;
	}

	/** Staff dashboards only: the feed names guests. */
	@GetMapping("/api/activity")
	@RequiresPermission(module = Module.DASHBOARD)
	public List<ActivityService.Item> latest(@RequestParam(defaultValue = "20") int limit) {
		if (!CurrentUser.require().role().isStaff()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Staff only");
		}
		return activity.latest(limit);
	}
}
