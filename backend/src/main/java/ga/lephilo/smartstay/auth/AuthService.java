package ga.lephilo.smartstay.auth;

import ga.lephilo.smartstay.notifications.NoticeService;
import ga.lephilo.smartstay.security.SecuritySettingsService;
import ga.lephilo.smartstay.notifications.NoticeKind;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.PermissionService;
import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.audit.AuditCat;
import ga.lephilo.smartstay.audit.AuditService;
import ga.lephilo.smartstay.audit.AuditService.Text;
import ga.lephilo.smartstay.audit.Risk;
import ga.lephilo.smartstay.auth.AuthDtos.ActivateRequest;
import ga.lephilo.smartstay.auth.AuthDtos.CodeSent;
import ga.lephilo.smartstay.auth.AuthDtos.LoginResponse;
import ga.lephilo.smartstay.auth.AuthDtos.Me;
import ga.lephilo.smartstay.auth.AuthDtos.MyGrant;
import ga.lephilo.smartstay.auth.AuthDtos.RegisterRequest;
import ga.lephilo.smartstay.common.ApiException;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.loyalty.LoyaltyService;
import ga.lephilo.smartstay.messaging.Channel;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Sign-in (password, then an SMS code for staff with MFA), guest self-registration with a
 * verification code, and activation of invited staff accounts.
 *
 * <p>Methods that count failures use {@code noRollbackFor = ApiException.class}: the failed attempt
 * and its audit entry must be saved even though the request fails.
 */
@Service
public class AuthService {

	/** Loyalty points given to a guest who signs up. */
	static final int WELCOME_POINTS = LoyaltyService.WELCOME_POINTS;

	private final AppUserRepository users;
	private final GuestRepository guests;
	private final PasswordEncoder encoder;
	private final OtpService otp;
	private final OtpChallengeRepository challenges;
	private final AuditService audit;
	private final PermissionService permissions;
	private final SessionManager sessions;
	private final NoticeService notices;
	/** Hash compared when the email is unknown, so both cases take the same time. */
	private final String dummyHash;

	private final SecuritySettingsService security;
	private final LoyaltyService loyalty;

	public AuthService(AppUserRepository users, GuestRepository guests, PasswordEncoder encoder, OtpService otp,
			OtpChallengeRepository challenges, AuditService audit, PermissionService permissions, SessionManager sessions,
			NoticeService notices, LoyaltyService loyalty, SecuritySettingsService security) {
		this.security = security;
		this.loyalty = loyalty;
		this.notices = notices;
		this.users = users;
		this.guests = guests;
		this.encoder = encoder;
		this.otp = otp;
		this.challenges = challenges;
		this.audit = audit;
		this.permissions = permissions;
		this.sessions = sessions;
		this.dummyHash = encoder.encode("not-a-real-password");
	}

	@Transactional(noRollbackFor = ApiException.class)
	public LoginResponse login(String email, String password, HttpServletRequest req, HttpServletResponse res) {
		AppUser user = users.findByEmail(email.trim()).orElse(null);
		if (user == null || user.getPasswordHash() == null) {
			encoder.matches(password, dummyHash);
			audit.recordSystem(AuditCat.AUTH, "auth.login-failed", null,
					new Text("Failed sign-in for unknown account " + email, "Échec de connexion pour un compte inconnu " + email), Risk.LOW);
			throw invalidCredentials();
		}
		if (!encoder.matches(password, user.getPasswordHash())) {
			int lockAfter = security.current().lockAfter();
			boolean suspended = user.recordFailedLogin(lockAfter);
			if (suspended) {
				audit.recordSystem(AuditCat.AUTH, "auth.locked", user.getId().toString(),
						new Text(lockAfter + " failed sign-ins for " + user.getEmail() + " (account suspended)",
								lockAfter + " échecs de connexion pour " + user.getEmail() + " (compte suspendu)"), Risk.HIGH);
				notices.post(NoticeKind.SYSTEM, NoticeService.ADMINS, true,
						"Account " + user.getEmail() + " locked after " + lockAfter + " wrong passwords",
						"Compte " + user.getEmail() + " bloqué après " + lockAfter + " mots de passe erronés", "/security");
				throw suspendedError();
			}
			audit.recordSystem(AuditCat.AUTH, "auth.login-failed", user.getId().toString(),
					new Text("Wrong password for " + user.getEmail(), "Mot de passe erroné pour " + user.getEmail()),
					user.getFailedLogins() >= 3 ? Risk.MEDIUM : Risk.LOW);
			throw invalidCredentials();
		}
		requireActive(user);
		if (user.getRole().isStaff() && user.isMfaEnabled()) {
			Channel channel = user.getPhone() != null ? Channel.SMS : Channel.EMAIL;
			return LoginResponse.mfa(codeSent(otp.issue(user, OtpPurpose.LOGIN_MFA, channel, true), user));
		}
		return LoginResponse.signedIn(signIn(user, false, req, res));
	}

	@Transactional(noRollbackFor = ApiException.class)
	public Me verifyMfa(UUID challengeId, String code, HttpServletRequest req, HttpServletResponse res) {
		OtpChallenge c;
		try {
			c = otp.verify(challengeId, OtpPurpose.LOGIN_MFA, code);
		}
		catch (ApiException ex) {
			if ("invalid-code".equals(ex.code())) {
				challenges.findById(challengeId).flatMap(x -> users.findById(x.getUserId())).ifPresent(u ->
						audit.recordSystem(AuditCat.AUTH, "auth.mfa-wrong", u.getId().toString(),
								new Text("Wrong sign-in code for " + u.getEmail(), "Code de connexion erroné pour " + u.getEmail()), Risk.LOW));
			}
			if ("too-many-attempts".equals(ex.code())) {
				challenges.findById(challengeId).flatMap(x -> users.findById(x.getUserId())).ifPresent(u ->
						audit.recordSystem(AuditCat.AUTH, "auth.mfa-failed", u.getId().toString(),
								new Text("Too many wrong sign-in codes for " + u.getEmail(), "Trop de codes de connexion erronés pour " + u.getEmail()), Risk.HIGH));
			}
			throw ex;
		}
		AppUser user = users.findById(c.getUserId()).orElseThrow(AuthService::invalidCredentials);
		requireActive(user);
		return signIn(user, true, req, res);
	}

	/** A new code for a sign-in or sign-up challenge (not for invitations). */
	@Transactional
	public CodeSent resend(UUID challengeId) {
		OtpChallenge old = challenges.findById(challengeId)
				.filter(c -> c.getPurpose() != OtpPurpose.INVITE && c.getConsumedAt() == null)
				.orElseThrow(() -> ApiException.badRequest("code-expired", "Start again to get a new code."));
		AppUser user = users.findById(old.getUserId()).orElseThrow();
		return codeSent(otp.issue(user, old.getPurpose(), old.getChannel(), false), user);
	}

	@Transactional
	public CodeSent register(RegisterRequest r) {
		PasswordPolicy.check(r.password());
		AppUser user = users.findByEmail(r.email().trim()).orElse(null);
		if (user != null && user.getStatus() != UserStatus.PENDING) {
			throw ApiException.conflict("email-taken", "An account already exists with this email. Sign in instead.");
		}
		Guest guest;
		if (user == null) {
			guest = guests.save(new Guest(r.name().trim(), r.email().trim(), r.phone().trim(), r.nationality()));
			user = new AppUser(r.name().trim(), r.email(), r.phone().trim(), Role.GUEST, UserStatus.PENDING);
			user.setGuestId(guest.getId());
		}
		else { // an unfinished sign-up: start it again with the new details
			guest = guests.findById(user.getGuestId()).orElseThrow();
			guest.setName(r.name().trim());
			guest.setPhone(r.phone().trim());
			if (r.nationality() != null && !r.nationality().isBlank()) {
				guest.setNationality(r.nationality());
			}
			user.setName(r.name().trim());
			user.setPhone(r.phone().trim());
		}
		guest.setAddress(r.address());
		guest.setIdType(r.idType());
		guest.setIdNumber(r.idNumber());
		guest.setPreferences(r.preferences());
		guest.setMarketing(Boolean.TRUE.equals(r.marketing()));
		user.setPasswordHash(encoder.encode(r.password()));
		user.setLang(r.lang());
		user = users.save(user);
		Channel channel = r.verifyBy() == null ? Channel.SMS : r.verifyBy();
		return codeSent(otp.issue(user, OtpPurpose.REGISTER, channel, true), user);
	}

	@Transactional(noRollbackFor = ApiException.class)
	public Me verifyRegistration(UUID challengeId, String code, HttpServletRequest req, HttpServletResponse res) {
		OtpChallenge c = otp.verify(challengeId, OtpPurpose.REGISTER, code);
		AppUser user = users.findById(c.getUserId()).orElseThrow();
		if (user.getStatus() == UserStatus.PENDING) {
			user.setStatus(UserStatus.ACTIVE);
			guests.findById(user.getGuestId()).ifPresent(loyalty::welcome);
			audit.recordAs(user.toSessionUser(), AuditCat.GUEST_DATA, "guest.register", user.getGuestId().toString(),
					new Text("Guest signed up: " + user.getName() + " (verified by " + c.getChannel().wire() + ")",
							"Inscription client : " + user.getName() + " (vérifiée par " + c.getChannel().wire() + ")"), null);
		}
		requireActive(user);
		return signIn(user, false, req, res);
	}

	@Transactional(noRollbackFor = ApiException.class)
	public void activate(ActivateRequest r) {
		AppUser user = users.findByEmail(r.email().trim())
				.filter(u -> u.getStatus() == UserStatus.INVITED)
				.orElseThrow(() -> ApiException.badRequest("code-expired", "This activation code is no longer valid. Ask an administrator for a new invitation."));
		OtpChallenge c = challenges.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), OtpPurpose.INVITE)
				.orElseThrow(() -> ApiException.badRequest("code-expired", "This activation code is no longer valid. Ask an administrator for a new invitation."));
		otp.verify(c.getId(), OtpPurpose.INVITE, r.code());
		PasswordPolicy.check(r.password());
		user.setPasswordHash(encoder.encode(r.password()));
		user.setStatus(UserStatus.ACTIVE);
		audit.recordAs(user.toSessionUser(), AuditCat.USER, "user.activate", user.getId().toString(),
				new Text("Activated staff account " + user.getEmail(), "Compte personnel " + user.getEmail() + " activé"), null);
	}

	@Transactional
	public void logout(HttpServletRequest req) {
		CurrentUser.find().ifPresent(u -> audit.recordAs(u, AuditCat.AUTH, "auth.logout", u.getName(),
				new Text("Signed out", "Déconnexion"), null));
		sessions.end(req);
	}

	@Transactional(readOnly = true)
	public Me me() {
		SessionUser s = CurrentUser.require();
		AppUser user = users.findById(s.id()).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in first"));
		return toMe(user);
	}

	public Me toMe(AppUser u) {
		Map<String, String> perms = new LinkedHashMap<>();
		permissions.effective(u.getId(), u.getRole()).forEach((m, p) -> perms.put(m.wire(), p.wire()));
		List<MyGrant> grants = u.getRole().isStaff()
				? permissions.activeGrants(u.getId()).stream().map(g -> new MyGrant(g.module().wire(), g.level().wire(), g.until())).toList()
				: List.of();
		return new Me(u.getId(), u.getRole(), u.getName(), u.getEmail(), u.getPhone(), u.getGuestId(), u.getLang(), perms, grants);
	}

	private Me signIn(AppUser user, boolean withMfa, HttpServletRequest req, HttpServletResponse res) {
		user.recordLogin();
		sessions.start(user, req, res);
		audit.recordAs(user.toSessionUser(), AuditCat.AUTH, "auth.login", user.getId().toString(),
				withMfa ? new Text("Signed in with MFA", "Connexion avec MFA") : new Text("Signed in", "Connexion"), null);
		return toMe(user);
	}

	private static void requireActive(AppUser user) {
		switch (user.getStatus()) {
			case ACTIVE -> { }
			case SUSPENDED -> throw suspendedError();
			case INVITED -> throw new ApiException(HttpStatus.FORBIDDEN, "account-not-activated", "Activate your account with the code from your invitation email first");
			case PENDING -> throw new ApiException(HttpStatus.FORBIDDEN, "account-not-verified", "Finish signing up: enter the code we sent you");
		}
	}

	private static CodeSent codeSent(OtpChallenge c, AppUser user) {
		return new CodeSent(c.getId(), c.getChannel(), OtpService.hint(user, c.getChannel()));
	}

	private static ApiException invalidCredentials() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "invalid-credentials", "Wrong email or password");
	}

	private static ApiException suspendedError() {
		return new ApiException(HttpStatus.FORBIDDEN, "account-suspended", "This account is suspended. Contact an administrator.");
	}
}
