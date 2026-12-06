package ga.lephilo.smartstay.auth;

import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ga.lephilo.smartstay.auth.AuthDtos.ActivateRequest;
import ga.lephilo.smartstay.auth.AuthDtos.CodeSent;
import ga.lephilo.smartstay.auth.AuthDtos.CsrfResponse;
import ga.lephilo.smartstay.auth.AuthDtos.LoginRequest;
import ga.lephilo.smartstay.auth.AuthDtos.LoginResponse;
import ga.lephilo.smartstay.auth.AuthDtos.Me;
import ga.lephilo.smartstay.auth.AuthDtos.RegisterRequest;
import ga.lephilo.smartstay.auth.AuthDtos.ResendRequest;
import ga.lephilo.smartstay.auth.AuthDtos.VerifyRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

	private final AuthService auth;

	public AuthController(AuthService auth) {
		this.auth = auth;
	}

	/** Sets the XSRF-TOKEN cookie; call once before the first POST. */
	@GetMapping("/csrf")
	public CsrfResponse csrf(CsrfToken token) {
		return new CsrfResponse(token.getHeaderName(), token.getToken());
	}

	@PostMapping("/login")
	public LoginResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest req, HttpServletResponse res) {
		return auth.login(body.email(), body.password(), req, res);
	}

	@PostMapping("/mfa")
	public Me mfa(@Valid @RequestBody VerifyRequest body, HttpServletRequest req, HttpServletResponse res) {
		return auth.verifyMfa(body.challengeId(), body.code(), req, res);
	}

	@PostMapping("/resend")
	public CodeSent resend(@Valid @RequestBody ResendRequest body) {
		return auth.resend(body.challengeId());
	}

	@PostMapping("/register")
	@ResponseStatus(HttpStatus.CREATED)
	public CodeSent register(@Valid @RequestBody RegisterRequest body) {
		return auth.register(body);
	}

	@PostMapping("/register/verify")
	public Me verifyRegistration(@Valid @RequestBody VerifyRequest body, HttpServletRequest req, HttpServletResponse res) {
		return auth.verifyRegistration(body.challengeId(), body.code(), req, res);
	}

	@PostMapping("/activate")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void activate(@Valid @RequestBody ActivateRequest body) {
		auth.activate(body);
	}

	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void logout(HttpServletRequest req) {
		auth.logout(req);
	}

	@GetMapping("/me")
	public Me me() {
		return auth.me();
	}
}
