package ga.lephilo.smartstay.messaging;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.common.HotelProperties;

/**
 * Writes a {@link Template} as an email: the subject, an HTML page in the auberge's colours
 * ({@code resources/email/layout.html}, styles inline because many mail programs drop the rest) and the same
 * content as plain text. See {@link Template} for how the texts are laid out.
 *
 * <p>The layout is read from the template before the variables go in, and every value is escaped, so nothing a
 * guest or a member of staff typed can change the page.
 */
@Component
public class EmailRenderer {

	public record Rendered(String subject, String text, String html) {
	}

	private static final Pattern VARIABLE = Pattern.compile("\\{(\\w+)}");

	private final String layout;
	private final HotelProperties hotel;

	public EmailRenderer(HotelProperties hotel) {
		this.hotel = hotel;
		try {
			this.layout = new ClassPathResource("email/layout.html").getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public Rendered render(Template template, Lang lang, Map<String, String> values) {
		Map<String, String> vars = new HashMap<>(values);
		vars.putIfAbsent("phone", hotel.phone());
		UnaryOperator<String> plain = s -> fill(s, vars);
		UnaryOperator<String> html = s -> fill(HtmlUtils.htmlEscape(s, "UTF-8"), escaped(vars));

		String subject = plain.apply(template.subject(lang)).replaceAll("\\s+", " ").strip();
		List<String> lines = template.body(lang).lines().filter(l -> !l.isBlank()).toList();
		String footer = footer(template, lang);
		String preheader = lines.stream().filter(l -> !isMarked(l)).findFirst().map(html).orElse("");

		String page = fillLayout(Map.of(
				"lang", lang.name().toLowerCase(),
				"subject", HtmlUtils.htmlEscape(subject, "UTF-8"),
				"preheader", preheader,
				"title", html.apply(template.title(lang)),
				"content", htmlBlocks(lines, html),
				"footer", "<b style=\"color:#1b3a28;\">Auberge Le Philo</b> &middot; Ozouri, Port-Gentil, Gabon<br>"
						+ "<a href=\"tel:" + hotel.phone().replaceAll("[^+0-9]", "") + "\" style=\"color:#a8851c;text-decoration:none;\">"
						+ HtmlUtils.htmlEscape(hotel.phone(), "UTF-8") + "</a><br>" + HtmlUtils.htmlEscape(footer, "UTF-8")));
		String text = plain.apply(template.title(lang)) + "\n\n" + textBlocks(lines, plain) + "\n--\nAuberge Le Philo · Ozouri, Port-Gentil, Gabon\n"
				+ hotel.phone() + "\n" + footer + "\n";
		return new Rendered(subject, text, page);
	}

	private static String footer(Template template, Lang lang) {
		boolean fr = lang == Lang.FR;
		if (template.staff()) {
			return fr ? "Envoyé automatiquement par SmartStay, le système de gestion de l’auberge."
					: "Sent automatically by SmartStay, the auberge's management system.";
		}
		if (template.secret()) {
			return fr ? "Vous recevez cet email parce que cette adresse a servi à créer un compte." : "You get this email because this address was used to create an account.";
		}
		return fr ? "Choisissez les emails que vous recevez dans Notifications, sur votre compte, ou demandez à la réception."
				: "Choose which emails you get under Notifications in your account, or ask the reception.";
	}

	// ── Blocks ───────────────────────────────────────────────────────────────

	private static boolean isMarked(String line) {
		return line.startsWith("== ") || line.startsWith("- ") || line.startsWith("* ") || line.startsWith("~ ");
	}

	private static String htmlBlocks(List<String> lines, UnaryOperator<String> fill) {
		StringBuilder out = new StringBuilder();
		List<String> rows = new ArrayList<>();
		for (String line : lines) {
			boolean row = line.startsWith("- ") || line.startsWith("* ");
			if (!row) {
				table(out, rows);
			}
			String rest = isMarked(line) ? line.substring(line.indexOf(' ') + 1) : line;
			if (row) {
				String[] cells = rest.split(" \\| ", 2);
				String border = rows.isEmpty() ? "" : "border-top:1px solid #e3ddcd;";
				boolean strong = line.startsWith("* ");
				rows.add("<tr><td style=\"padding:11px 18px;" + border + "color:#6b6459;font-size:13px;\">" + fill.apply(cells[0])
						+ "</td><td align=\"right\" style=\"padding:11px 18px;" + border + "font-weight:" + (strong ? "700;color:#1b3a28;font-size:17px;" : "600;font-size:14px;")
						+ "\">" + lineBreaks(fill.apply(cells[1])) + "</td></tr>");
			}
			else if (line.startsWith("== ")) {
				out.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" style=\"margin:22px 0;\"><tr>"
						+ "<td class=\"code\" align=\"center\" style=\"background:#f8f1dc;border:1px solid #c9a227;border-radius:14px;padding:20px 12px;"
						+ "font-family:Consolas,Menlo,monospace;font-size:36px;font-weight:700;letter-spacing:12px;color:#1b3a28;\">")
					.append(fill.apply(rest)).append("</td></tr></table>\n");
			}
			else if (line.startsWith("~ ")) {
				out.append("<p style=\"margin:18px 0 0;padding:12px 16px;background:#f9f6ee;border-left:3px solid #c9a227;font-size:13px;color:#6b6459;\">")
					.append(lineBreaks(fill.apply(rest))).append("</p>\n");
			}
			else {
				out.append("<p style=\"margin:0 0 14px;\">").append(lineBreaks(fill.apply(rest))).append("</p>\n");
			}
		}
		table(out, rows);
		return out.toString();
	}

	private static void table(StringBuilder out, List<String> rows) {
		if (!rows.isEmpty()) {
			out.append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" "
					+ "style=\"margin:20px 0;background:#f9f6ee;border:1px solid #e3ddcd;border-radius:14px;\">")
				.append(String.join("\n", rows)).append("</table>\n");
			rows.clear();
		}
	}

	private static String lineBreaks(String s) {
		return s.replaceAll("\\R", "<br>");
	}

	private static String textBlocks(List<String> lines, UnaryOperator<String> fill) {
		StringBuilder out = new StringBuilder();
		boolean inRows = false;
		for (String line : lines) {
			boolean row = line.startsWith("- ") || line.startsWith("* ");
			if (inRows && !row) {
				out.append('\n');
			}
			inRows = row;
			String rest = isMarked(line) ? line.substring(line.indexOf(' ') + 1) : line;
			out.append(fill.apply(row ? rest.replaceFirst(" \\| ", ": ") : rest)).append(row ? "\n" : "\n\n");
		}
		return out.toString().stripTrailing() + "\n";
	}

	// ── Variables ────────────────────────────────────────────────────────────

	private static Map<String, String> escaped(Map<String, String> vars) {
		Map<String, String> out = new HashMap<>();
		vars.forEach((k, v) -> out.put(k, HtmlUtils.htmlEscape(v, "UTF-8")));
		return out;
	}

	/** One pass: a value that itself contains {@code {…}} is left as it is. */
	private static String fill(String text, Map<String, String> vars) {
		return VARIABLE.matcher(text).replaceAll(m -> Matcher.quoteReplacement(vars.getOrDefault(m.group(1), m.group())));
	}

	private String fillLayout(Map<String, String> parts) {
		return Pattern.compile("\\{\\{(\\w+)}}").matcher(layout).replaceAll(m -> Matcher.quoteReplacement(parts.get(m.group(1))));
	}
}
