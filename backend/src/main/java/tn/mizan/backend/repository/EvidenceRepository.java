package tn.mizan.backend.repository;
import org.springframework.data.jpa.repository.JpaRepository;
import tn.mizan.backend.entity.Evidence;
import java.util.List;
public interface EvidenceRepository extends JpaRepository<Evidence, Integer> {
    List<Evidence> findByTransactionId(Integer transactionId);
    boolean existsByTransactionId(Integer transactionId);
}
