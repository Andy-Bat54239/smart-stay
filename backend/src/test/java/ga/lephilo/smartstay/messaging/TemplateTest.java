package ga.lephilo.smartstay.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import ga.lephilo.smartstay.auth.Lang;

class TemplateTest {

	@Test
	void subjectsAndBodiesAreFilledIn() {
		Map<String, String> vars = Map.of("ref", "LP-4811", "payRef", "TX70424", "amount", "1 000 FCFA", "method", "Airtel Money", "balance", "0 FCFA");
		for (Lang lang : Lang.values()) {
			assertThat(NotificationService.render(Template.PAYMENT_RECEIPT.subject(lang), vars)).contains("TX70424", "LP-4811").doesNotContain("{");
			assertThat(NotificationService.render(Template.PAYMENT_RECEIPT.body(lang), vars)).doesNotContain("{");
		}
	}
}
