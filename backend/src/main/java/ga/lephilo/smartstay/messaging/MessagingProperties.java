package ga.lephilo.smartstay.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code smartstay.messaging.*}
 *
 * @param from      sender address for emails
 * @param storeBody keep message bodies in {@code outbound_message} (development and tests only:
 *                  bodies contain sign-in codes)
 */
@ConfigurationProperties("smartstay.messaging")
public record MessagingProperties(
		@DefaultValue("SmartStay · Auberge Le Philo <no-reply@lephilo.ga>") String from,
		@DefaultValue("false") boolean storeBody) {
}
