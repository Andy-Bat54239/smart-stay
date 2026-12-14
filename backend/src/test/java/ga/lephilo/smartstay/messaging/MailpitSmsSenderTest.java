package ga.lephilo.smartstay.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class MailpitSmsSenderTest {

	@Test
	void anSmsBecomesAnEmailToThePhonesAddress() {
		JavaMailSender mail = mock(JavaMailSender.class);
		var sender = new MailpitSmsSender(mail, new MessagingProperties("SmartStay <no-reply@lephilo.ga>", true));

		assertThat(sender.send("+241 77 12 34 56", "Your code: 123456")).startsWith("mailpit-");

		ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
		verify(mail).send(sent.capture());
		assertThat(sent.getValue().getTo()).containsExactly("sms-24177123456@sms.localhost");
		assertThat(sent.getValue().getSubject()).isEqualTo("SMS to +241 77 12 34 56");
		assertThat(sent.getValue().getText()).isEqualTo("Your code: 123456");
	}
}
