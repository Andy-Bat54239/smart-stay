package ga.lephilo.smartstay.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MvcResult;

import ga.lephilo.smartstay.ApiTestSupport;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditEntryRepository;
import ga.lephilo.smartstay.common.HotelClock;
import ga.lephilo.smartstay.common.Money;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.rooms.RoomStatus;
import ga.lephilo.smartstay.rooms.RoomType;
import jakarta.servlet.http.Cookie;

@ExtendWith(OutputCaptureExtension.class)
class InvoiceTest extends ApiTestSupport {

	@Autowired
	HotelClock clock;
	@Autowired
	AuditEntryRepository audit;
	@Autowired
	JdbcClient jdbc;

	Cookie desk;
	Guest guest;
	String resId;
	String ref;

	@BeforeEach
	void aStayWithAPayment() throws Exception {
		desk = session(user(Role.RECEPTIONIST, false));
		guest = guestRecord("Jean Invoice");
		var room = room(RoomType.DUO, RoomStatus.AVAILABLE);
		LocalDate in = clock.today().plusDays(200);
		MvcResult r = mvc.perform(postJson("/api/reservations", """
				{"guestId":"%s","roomType":"Duo","roomId":"%s","checkIn":"%s","checkOut":"%s","adults":2}"""
				.formatted(guest.getId(), room.getId(), in, in.plusDays(2))).cookie(desk)).andReturn();
		resId = read(r, "$.id");
		ref = read(r, "$.ref");
		mvc.perform(postJson("/api/reservations/" + resId + "/payments", "{\"method\":\"cash\",\"amount\":50000}").cookie(desk)).andReturn();
	}

	private static String text(byte[] pdf) throws Exception {
		PdfReader reader = new PdfReader(pdf);
		StringBuilder out = new StringBuilder();
		for (int p = 1; p <= reader.getNumberOfPages(); p++) {
			out.append(new PdfTextExtractor(reader).getTextFromPage(p));
		}
		return out.toString();
	}

	@Test
	void theInvoiceIsAPdfWithTheFolioTotals() throws Exception {
		MvcResult f = mvc.perform(get("/api/reservations/" + resId + "/folio").cookie(desk)).andReturn();
		long total = ((Number) read(f, "$.total")).longValue();
		String no = read(f, "$.invoiceNo");

		MvcResult fr = mvc.perform(get("/api/reservations/" + resId + "/invoice.pdf?lang=fr").cookie(desk)).andReturn();
		assertThat(fr.getResponse().getStatus()).isEqualTo(200);
		assertThat(fr.getResponse().getContentType()).isEqualTo("application/pdf");
		assertThat(fr.getResponse().getHeader("Content-Disposition")).contains(no + ".pdf");
		String body = text(fr.getResponse().getContentAsByteArray());
		assertThat(body).contains("Facture " + no, "Jean Invoice", ref, "TVA 10 %", Money.fcfa(total), "Reste à payer", Money.fcfa(total - 50000));

		String en = text(mvc.perform(get("/api/reservations/" + resId + "/invoice.pdf?lang=en").cookie(desk)).andReturn().getResponse().getContentAsByteArray());
		assertThat(en).contains("Invoice " + no, "VAT 10 %", "Balance due");
	}

	@Test
	void guestsGetTheirOwnInvoiceOnly() throws Exception {
		var owner = user(Role.GUEST, false);
		jdbc.sql("UPDATE app_user SET guest_id = ? WHERE id = ?").params(guest.getId(), owner.getId()).update();
		assertThat(mvc.perform(get("/api/reservations/" + resId + "/invoice.pdf").cookie(session(owner))).andReturn().getResponse().getStatus()).isEqualTo(200);
		var other = user(Role.GUEST, false);
		jdbc.sql("UPDATE app_user SET guest_id = ? WHERE id = ?").params(guestRecord("Someone Else").getId(), other.getId()).update();
		assertThat(mvc.perform(get("/api/reservations/" + resId + "/invoice.pdf").cookie(session(other))).andReturn().getResponse().getStatus())
				.isIn(403, 404);
		assertThat(mvc.perform(postJson("/api/reservations/" + resId + "/invoice/email", "{}").cookie(session(owner))).andReturn().getResponse().getStatus())
				.isEqualTo(403);
	}

	@Test
	void financeListsFoliosWithoutBookingNotes() throws Exception {
		jdbc.sql("UPDATE reservation SET note = 'Allergic to peanuts' WHERE id = ?::uuid").param(resId).update();
		Cookie finance = session(user(Role.FINANCE, false));
		assertThat(mvc.perform(get("/api/reservations").cookie(finance)).andReturn().getResponse().getStatus()).isEqualTo(403);
		MvcResult list = mvc.perform(get("/api/billing/folios").cookie(finance)).andReturn();
		assertThat(list.getResponse().getStatus()).isEqualTo(200);
		String path = "$[?(@.id == '" + resId + "')]";
		assertThat((java.util.List<String>) read(list, path + ".ref")).containsExactly(ref);
		assertThat((java.util.List<String>) read(list, path + ".guestName")).containsExactly("Jean Invoice");
		assertThat((java.util.List<Object>) read(list, path + ".note")).containsOnlyNulls();
		assertThat((java.util.List<Number>) read(list, path + ".paid")).extracting(Number::longValue).containsExactly(50000L);

		assertThat(mvc.perform(get("/api/billing/folios").cookie(session(user(Role.HOUSEKEEPING, false)))).andReturn().getResponse().getStatus()).isEqualTo(403);
		assertThat(mvc.perform(get("/api/billing/folios").cookie(session(user(Role.GUEST, false)))).andReturn().getResponse().getStatus()).isEqualTo(403);
	}

	@Test
	void staffEmailTheInvoiceAsAnAttachment(CapturedOutput output) throws Exception {
		jdbc.sql("UPDATE guest SET email = ? WHERE id = ?").params("jean.invoice@test.ga", guest.getId()).update();
		MvcResult sent = mvc.perform(postJson("/api/reservations/" + resId + "/invoice/email", "{}").cookie(desk)).andReturn();
		assertThat(sent.getResponse().getStatus()).isEqualTo(200);
		assertThat((String) read(sent, "$.to")).isEqualTo("jean.invoice@test.ga");
		String no = read(sent, "$.invoiceNo");
		assertThat(output.getOut()).contains("Email to jean.invoice@test.ga").contains("[attached: " + no + ".pdf");
		assertThat(jdbc.sql("SELECT count(*) FROM outbound_message WHERE template = 'INVOICE' AND guest_id = ?").param(guest.getId()).query(Long.class).single())
				.isEqualTo(1);
		assertThat(audit.findAll()).anyMatch(e -> "billing.invoice.email".equals(e.getAction()) && ref.equals(e.getTarget()));

		jdbc.sql("UPDATE guest SET email = NULL WHERE id = ?").param(guest.getId()).update();
		assertThat((String) read(mvc.perform(postJson("/api/reservations/" + resId + "/invoice/email", "{}").cookie(desk)).andReturn(), "$.code"))
				.isEqualTo("guest-no-email");
	}
}
