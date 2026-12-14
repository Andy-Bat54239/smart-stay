package ga.lephilo.smartstay.billing;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PromoCodeRepository extends JpaRepository<PromoCode, String> {

	List<PromoCode> findByActiveTrueOrderByCode();

	List<PromoCode> findAllByOrderByCode();
}
