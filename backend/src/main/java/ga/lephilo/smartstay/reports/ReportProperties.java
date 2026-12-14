package ga.lephilo.smartstay.reports;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Report assumptions still to confirm with the client.
 *
 * @param costRatio      operating costs as a share of revenue, for GOPPAR
 * @param otaCommission  commission the OTAs take on their bookings
 */
@ConfigurationProperties("smartstay.reports")
public record ReportProperties(@DefaultValue("0.58") BigDecimal costRatio, @DefaultValue("0.15") BigDecimal otaCommission) {
}
