package tn.mizan.backend.repository;
import org.springframework.data.jpa.repository.JpaRepository;
import tn.mizan.backend.entity.Business;
import java.util.Optional;
public interface BusinessRepository extends JpaRepository<Business, Integer> {
    Optional<Business> findByUserId(Integer userId);
}
