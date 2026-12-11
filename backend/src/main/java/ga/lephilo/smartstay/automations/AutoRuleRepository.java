package ga.lephilo.smartstay.automations;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AutoRuleRepository extends JpaRepository<AutoRule, RuleId> {

	List<AutoRule> findAllByOrderById();
}
