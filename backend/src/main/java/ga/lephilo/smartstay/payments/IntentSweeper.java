package ga.lephilo.smartstay.payments;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Settles mobile-money requests nobody is polling (the page was closed, the callback never came), and
 * expires those the guest never answered.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "smartstay.payments.mobile-money.sweep", havingValue = "true", matchIfMissing = true)
public class IntentSweeper {

	private static final Logger log = LoggerFactory.getLogger(IntentSweeper.class);

	private final PaymentIntentRepository intents;
	private final MobileMoneyService mobileMoney;

	public IntentSweeper(PaymentIntentRepository intents, MobileMoneyService mobileMoney) {
		this.intents = intents;
		this.mobileMoney = mobileMoney;
	}

	@Scheduled(fixedDelayString = "${smartstay.payments.mobile-money.sweep-interval-ms:15000}", initialDelay = 15000)
	public void sweep() {
		for (UUID id : intents.findPendingIds()) {
			try {
				mobileMoney.refresh(id);
			}
			catch (RuntimeException ex) {
				log.warn("Could not settle mobile-money request {}", id, ex);
			}
		}
	}
}
