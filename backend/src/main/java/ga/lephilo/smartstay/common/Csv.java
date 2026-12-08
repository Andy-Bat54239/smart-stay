package ga.lephilo.smartstay.common;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;

/** UTF-8 CSV with a BOM, so Excel opens accents correctly. */
public final class Csv {

	private final StringBuilder sb = new StringBuilder("﻿");

	/** A header row: plain names, written as they are. */
	public Csv header(String... names) {
		sb.append(String.join(",", names)).append('\n');
		return this;
	}

	public Csv row(Object... cells) {
		sb.append(Arrays.stream(cells).map(c -> cell(c == null ? null : String.valueOf(c))).collect(Collectors.joining(","))).append('\n');
		return this;
	}

	public byte[] bytes() {
		return sb.toString().getBytes(StandardCharsets.UTF_8);
	}

	/** Quotes the value and neutralises spreadsheet formulas (=, +, -, @). */
	public static String cell(String v) {
		if (v == null) {
			return "\"\"";
		}
		String s = v;
		if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0 && !s.matches("[+-]?[0-9 ]+")) {
			s = "'" + s;
		}
		return "\"" + s.replace("\"", "\"\"") + "\"";
	}
}
