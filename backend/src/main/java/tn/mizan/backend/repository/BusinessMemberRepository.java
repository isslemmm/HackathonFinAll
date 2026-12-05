package tn.mizan.backend.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import tn.mizan.backend.entity.BusinessMember;
import java.util.List;
import java.util.Optional;

public interface BusinessMemberRepository extends JpaRepository<BusinessMember, Integer> {
    Optional<BusinessMember> findByUserId(Integer userId);
    Optional<BusinessMember> findByBusinessIdAndUserId(Integer businessId, Integer userId);
    List<BusinessMember> findByBusinessIdOrderByJoinedAtAsc(Integer businessId);
    long countByBusinessId(Integer businessId);
}
