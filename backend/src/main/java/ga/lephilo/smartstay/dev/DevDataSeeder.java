package ga.lephilo.smartstay.dev;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ga.lephilo.smartstay.access.Role;
import ga.lephilo.smartstay.auth.AppUser;
import ga.lephilo.smartstay.auth.AppUserRepository;
import ga.lephilo.smartstay.auth.Shift;
import ga.lephilo.smartstay.auth.UserStatus;
import ga.lephilo.smartstay.guests.Guest;
import ga.lephilo.smartstay.guests.GuestRepository;
import ga.lephilo.smartstay.guests.IdType;

/**
 * Demo accounts for local development ({@code dev} profile only), matching the frontend's demo
 * users (seed2.ts {@code seedUsers}, SessionContext {@code ROLE_PROFILES}). Runs once, on an empty
 * database. All accounts share the password {@code smartstay.dev.password} (application-dev.yml).
 */
@Component
@Profile("dev")
@org.springframework.core.annotation.Order(1)
public class DevDataSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);

	private record StaffSeed(String name, String email, String phone, Role role, UserStatus status, boolean mfa, Shift shift) {
	}

	private static final List<StaffSeed> STAFF = List.of(
			new StaffSeed("Admin Le Philo", "admin@lephilo.ga", "+241 07 70 00 80", Role.ADMIN, UserStatus.ACTIVE, true, null),
			new StaffSeed("Sophie Nzamba", "sophie@lephilo.ga", "+241 07 70 00 02", Role.MANAGER, UserStatus.ACTIVE, true, null),
			new StaffSeed("Marc Obono", "marc@lephilo.ga", "+241 07 70 00 03", Role.RECEPTIONIST, UserStatus.ACTIVE, true, Shift.MORNING),
			new StaffSeed("Nadège Ella", "nadege@lephilo.ga", "+241 07 70 00 04", Role.RECEPTIONIST, UserStatus.ACTIVE, true, Shift.EVENING),
			new StaffSeed("Amina Mba", "amina@lephilo.ga", "+241 07 70 00 05", Role.HOUSEKEEPING, UserStatus.ACTIVE, true, Shift.MORNING),
			new StaffSeed("Rodrigue Nguema", "rodrigue@lephilo.ga", "+241 07 70 00 06", Role.HOUSEKEEPING, UserStatus.ACTIVE, true, Shift.MORNING),
			new StaffSeed("Estelle Moussavou", "estelle@lephilo.ga", "+241 07 70 00 07", Role.HOUSEKEEPING, UserStatus.ACTIVE, false, Shift.EVENING),
			new StaffSeed("Pierre Mvé", "pierre@lephilo.ga", "+241 07 70 00 08", Role.FINANCE, UserStatus.ACTIVE, true, null),
			new StaffSeed("Hervé Bouanga", "herve@lephilo.ga", "+241 07 70 00 09", Role.RECEPTIONIST, UserStatus.SUSPENDED, false, Shift.NIGHT));

	private final AppUserRepository users;
	private final GuestRepository guests;
	private final PasswordEncoder encoder;
	private final String password;

	public DevDataSeeder(AppUserRepository users, GuestRepository guests, PasswordEncoder encoder,
			@Value("${smartstay.dev.password}") String password) {
		this.users = users;
		this.guests = guests;
		this.encoder = encoder;
		this.password = password;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (users.count() > 0) {
			return;
		}
		String hash = encoder.encode(password);
		for (StaffSeed s : STAFF) {
			AppUser u = new AppUser(s.name(), s.email(), s.phone(), s.role(), s.status());
			u.setPasswordHash(hash);
			u.setMfaEnabled(s.mfa());
			u.setShift(s.shift());
			users.save(u);
		}

		Guest jean = new Guest("Jean Amvam", "jean.amvam@email.com", "+241 07 12 34 56", "Gabon");
		jean.setVip(true);
		jean.setLoyalty(2450);
		jean.setStays(6);
		jean.setPreferences(List.of("Sea view", "Late checkout", "Non-smoking"));
		jean.setIdType(IdType.CNI);
		jean.setIdNumber("GA0014856");
		jean.setAddress("Port-Gentil");
		jean.setMarketing(true);
		jean = guests.save(jean);
		AppUser guest = new AppUser("Jean Amvam", "client@lephilo.ga", "+241 07 12 34 56", Role.GUEST, UserStatus.ACTIVE);
		guest.setGuestId(jean.getId());
		guest.setPasswordHash(hash);
		users.save(guest);

		log.info("Dev data: {} staff accounts + guest client@lephilo.ga (password: smartstay.dev.password in application-dev.yml)", STAFF.size());
	}
}
