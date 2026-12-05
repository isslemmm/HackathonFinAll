package tn.mizan.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import tn.mizan.backend.entity.Invitation;
import java.util.List;
import java.util.Optional;

public interface InvitationRepository extends JpaRepository<Invitation, Integer> {
    List<Invitation> findByBusinessIdOrderByExpiresAtAsc(Integer businessId);
    Optional<Invitation> findByToken(String token);
    Optional<Invitation> findByBusinessIdAndEmailIgnoreCase(Integer businessId, String email);
}
