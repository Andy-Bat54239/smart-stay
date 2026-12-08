package ga.lephilo.smartstay.common;

import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Every error leaves the API as an RFC 9457 problem with a {@code code} property. */
@RestControllerAdvice
public class ApiExceptionHandler {

	@ExceptionHandler(ApiException.class)
	ProblemDetail handle(ApiException ex) {
		return problem(ex.status(), ex.code(), ex.getMessage());
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail handle(MethodArgumentNotValidException ex) {
		ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "validation", "Some fields are invalid");
		Map<String, String> fields = ex.getBindingResult().getFieldErrors().stream()
				.collect(Collectors.toMap(f -> f.getField(), f -> String.valueOf(f.getDefaultMessage()), (a, b) -> a));
		pd.setProperty("fields", fields);
		return pd;
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ProblemDetail handle(HttpMessageNotReadableException ex) {
		return problem(HttpStatus.BAD_REQUEST, "invalid-body", "The request body is missing or malformed");
	}

	/**
	 * Database rules that a concurrent request can break between our checks and the commit, e.g. two
	 * people booking the same room at the same moment (exclusion constraint reservation_no_overlap).
	 */
	@ExceptionHandler(DataIntegrityViolationException.class)
	ProblemDetail handle(DataIntegrityViolationException ex) {
		String msg = String.valueOf(ex.getMostSpecificCause().getMessage());
		if (msg.contains("reservation_no_overlap")) {
			return problem(HttpStatus.CONFLICT, "room-unavailable", "This room was just booked for some of these nights");
		}
		if (msg.contains("app_user_email_ux")) {
			return problem(HttpStatus.CONFLICT, "email-taken", "An account already exists with this email");
		}
		return problem(HttpStatus.CONFLICT, "conflict", "The change conflicts with existing data");
	}

	public static ProblemDetail problem(HttpStatus status, String code, String detail) {
		ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
		pd.setTitle(status.getReasonPhrase());
		pd.setProperty("code", code);
		return pd;
	}
}
