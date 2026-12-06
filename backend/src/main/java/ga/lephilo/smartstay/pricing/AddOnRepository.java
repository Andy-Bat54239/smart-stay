package ga.lephilo.smartstay.pricing;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AddOnRepository extends JpaRepository<AddOn, String> {

	List<AddOn> findByActiveTrueOrderByPrice();
}
