package ga.lephilo.smartstay.auth;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OtpChallengeRepository extends JpaRepository<OtpChallenge, UUID> {

	Optional<OtpChallenge> findFirstByUserIdAndPurposeOrderByCreatedAtDesc(UUID userId, OtpPurpose purpose);

	List<OtpChallenge> findByUserIdAndPurposeAndConsumedAtIsNull(UUID userId, OtpPurpose purpose);
}
