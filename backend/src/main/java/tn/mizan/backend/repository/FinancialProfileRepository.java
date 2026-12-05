package tn.mizan.backend.repository;
import org.springframework.data.jpa.repository.JpaRepository;
import tn.mizan.backend.entity.FinancialProfile;
import java.util.List;
public interface FinancialProfileRepository extends JpaRepository<FinancialProfile, Integer> {
    List<FinancialProfile> findByBusinessIdOrderByGeneratedAtDesc(Integer businessId);
}
