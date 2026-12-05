package tn.mizan.backend.repository;
import org.springframework.data.jpa.repository.JpaRepository;
import tn.mizan.backend.entity.SharingConsent;
import java.util.List;
import java.util.Optional;
public interface SharingConsentRepository extends JpaRepository<SharingConsent, Integer> {
    Optional<SharingConsent> findByTokenHash(String tokenHash);
    List<SharingConsent> findByFinancialProfileId(Integer financialProfileId);
}
