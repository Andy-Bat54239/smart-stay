package ga.lephilo.smartstay.common;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * One page of a list, as the frontend's {@code Page<T>} (src/api/types.ts): the rows, the number of rows matching
 * the filters, the page number (from 0) and the page size.
 */
public record PageOf<T>(List<T> items, long total, int page, int size) {

	/** Default and largest page size for history lists. */
	public static final int DEFAULT_SIZE = 25;
	public static final int MAX_SIZE = 100;

	public static <E, T> PageOf<T> of(Page<E> page, Function<E, T> mapper) {
		return new PageOf<>(page.getContent().stream().map(mapper).toList(), page.getTotalElements(), page.getNumber(), page.getSize());
	}

	/** Rows already mapped in bulk (several lookups for the whole page). */
	public static <E, T> PageOf<T> of(Page<E> page, List<T> items) {
		return new PageOf<>(items, page.getTotalElements(), page.getNumber(), page.getSize());
	}

	/** A request for page {@code page} (from 0) of {@code size} rows, clamped to 1–{@value #MAX_SIZE}. */
	public static PageRequest request(int page, int size, Sort sort) {
		return PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_SIZE), sort);
	}
}
