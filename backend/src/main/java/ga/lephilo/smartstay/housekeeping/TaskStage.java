package ga.lephilo.smartstay.housekeeping;

import java.util.EnumSet;
import java.util.Set;

import ga.lephilo.smartstay.common.WireEnum;

/** A cleaning task's stage. DONE means inspected; CANCELLED means the room stopped being dirty another way. */
public enum TaskStage implements WireEnum {
	TODO, IN_PROGRESS, INSPECTION, DONE, CANCELLED;

	public static final Set<TaskStage> OPEN = EnumSet.of(TODO, IN_PROGRESS, INSPECTION);

	public boolean isOpen() {
		return OPEN.contains(this);
	}

	@Override
	public String wire() {
		return name().toLowerCase().replace('_', '-');
	}
}
