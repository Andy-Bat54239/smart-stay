package ga.lephilo.smartstay.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import ga.lephilo.smartstay.auth.Lang;
import ga.lephilo.smartstay.common.HotelProperties;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

class EmailRendererTest {

	static final Map<String, String> VARS = Map.ofEntries(Map.entry("code", "123456"), Map.entry("name", "Awa"), Map.entry("minutes", "10"),
			Map.entry("ref", "LP-1"), Map.entry("room", "Duo 201"), Map.entry("checkIn", "1 Jan 2027"), Map.entry("checkOut", "2 Jan 2027"),
			Map.entry("nights", "1"), Map.entry("total", "50 000 FCFA"), Map.entry("payRef", "TX1"), Map.entry("amount", "10 000 FCFA"),
			Map.entry("method", "Cash"), Map.entry("balance", "40 000 FCFA"), Map.entry("deposit", "15 000 FCFA"), Map.entry("directions", "Ozouri"),
			Map.entry("invoiceNo", "FAC-1"), Map.entry("file", "FAC-1.pdf"), Map.entry("report", "Revenue"), Map.entry("period", "June"),
			Map.entry("schedule", "Weekly"), Map.entry("title", "Soirée"), Map.entry("body", "Ce soir"));

	final EmailRenderer renderer = new EmailRenderer(new HotelProperties("+241 074 10 60 80", "Ozouri", "Ozouri", new BigDecimal("0.30")));

	@ParameterizedTest
	@EnumSource(Template.class)
	void everyEmailIsCompleteInBothLanguagesAndFormats(Template template) {
		for (Lang lang : Lang.values()) {
			EmailRenderer.Rendered mail = renderer.render(template, lang, VARS);
			assertThat(mail.subject()).isNotBlank().doesNotContain("{");
			assertThat(mail.text()).doesNotContainPattern("\\{\\w+}").doesNotContain("<", "== ", " | ");
			assertThat(mail.html()).startsWith("<!DOCTYPE html>").contains("<html lang=\"" + lang.name().toLowerCase() + "\"", "cid:logo", "#1b3a28")
				.doesNotContain("{{", "== ", "~ ").doesNotContainPattern("\\{(code|name|ref|phone|total|body|title)}");
		}
	}

	@Test
	void theCodeStandsOutAndValuesGoInATable() {
		assertThat(renderer.render(Template.LOGIN_CODE, Lang.EN, VARS).html()).containsPattern("class=\"code\"[^>]*>123456</td>");
		EmailRenderer.Rendered booking = renderer.render(Template.BOOKING_CONFIRMATION, Lang.FR, VARS);
		assertThat(booking.html()).contains(">Chambre</td>", ">Duo 201</td>", ">50 000 FCFA</td>");
		assertThat(booking.text()).contains("Chambre: Duo 201\n", "Total: 50 000 FCFA");
	}

	@Test
	void whatPeopleTypeCannotChangeThePage() {
		EmailRenderer.Rendered mail = renderer.render(Template.BROADCAST, Lang.FR,
				Map.of("title", "Soirée <b>\nBcc: x@y.ga", "body", "== pas un code\n<script>alert(1)</script> {phone} {{content}}"));
		assertThat(mail.subject()).isEqualTo("Soirée <b> Bcc: x@y.ga");
		assertThat(mail.html()).doesNotContain("<script>", "<b>\n", "class=\"code\" align")
			.contains("== pas un code<br>&lt;script&gt;", "{phone} {{content}}");
	}

	@Test
	void theMessageHoldsTextHtmlLogoAndAttachment() throws Exception {
		MimeMessage[] sent = new MimeMessage[1];
		JavaMailSenderImpl mail = new JavaMailSenderImpl() {
			@Override
			public void send(MimeMessage m) {
				sent[0] = m;
			}

			@Override
			public MimeMessage createMimeMessage() {
				return new MimeMessage(Session.getInstance(new Properties()));
			}
		};
		new SmtpEmailSender(mail, new MessagingProperties("SmartStay <no-reply@lephilo.ga>", false)).send("awa@test.ga",
				renderer.render(Template.INVOICE, Lang.FR, VARS), List.of(new EmailSender.Attachment("FAC-1.pdf", "application/pdf", new byte[] { 1 })));
		sent[0].saveChanges();
		var out = new java.io.ByteArrayOutputStream();
		sent[0].writeTo(out);
		assertThat(out.toString(java.nio.charset.StandardCharsets.UTF_8)).contains("multipart/alternative", "text/plain", "text/html",
				"Content-ID: <logo>", "image/png", "FAC-1.pdf");
	}
}
