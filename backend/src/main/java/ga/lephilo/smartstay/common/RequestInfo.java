package ga.lephilo.smartstay.common;

import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Request details needed outside controllers (the audit log records the client IP). */
public final class RequestInfo {

	private RequestInfo() {
	}

	public static String clientIp() {
		if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
			return attrs.getRequest().getRemoteAddr();
		}
		return null;
	}
}
