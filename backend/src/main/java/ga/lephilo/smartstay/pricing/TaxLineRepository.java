package ga.lephilo.smartstay.pricing;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TaxLineRepository extends JpaRepository<TaxLine, String> {

	List<TaxLine> findAllByOrderBySort();
}
